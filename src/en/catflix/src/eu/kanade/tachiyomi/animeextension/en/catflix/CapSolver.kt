package eu.kanade.tachiyomi.animeextension.en.catflix

import com.dylibso.chicory.runtime.Instance
import com.dylibso.chicory.wasm.Parser
import keiyoushi.utils.parseAs
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.math.BigInteger

/**
 * STAGE 3 — solves edge.catflix.mov's Cap (hashwx) proof-of-work challenge so
 * we can obtain a short-lived x-cap-pass token, mirroring what cap.js does in
 * the browser (interpreted path only — we deliberately skip the "compiled
 * per-challenge WASM submodule" fast path from cap.js, since it needs to
 * recompile a module the server hands back mid-solve; the plain
 * hashwx_exec(ctx, nonce) loop below is slower but far simpler and is the
 * documented fallback cap.js itself uses when the compiled path is unavailable).
 *
 * UNVERIFIED (no local compiler to test against): exact Chicory memory/export
 * call names below, and the exact JSON shape /redeem expects for "solutions".
 * If the build fails here, the compiler error will say exactly which name is
 * wrong and we fix it directly — same as every other stage so far.
 */
object CapSolver {

    private const val SITE_KEY = "bf90841f73" // keyed to catflix.mov's hostname, from cap.js's `f` map
    private const val EDGE_BASE = "https://edge.catflix.mov"

    @Serializable
    class ChallengeResponse(
        val token: String,
        val challenges: List<ChallengeEntry>,
    )

    @Serializable
    class ChallengeEntry(
        val protocol: String,
        val payload: ChallengePayload,
    )

    @Serializable
    class ChallengePayload(
        val c: String, // 64 hex chars = 32-byte seed
        val d: Long,   // difficulty divisor
        val n: Long,   // nonce search space size
    )

    @Serializable
    class RedeemRequest(
        val token: String,
        val solutions: List<Long>,
    )

    @Serializable
    class RedeemResponse(
        val success: Boolean = false,
        val pass: String? = null,
        val ttl: Long? = null,
        val error: String? = null,
    )

    private var cached: Pair<String, Long>? = null // (pass, expiresAtEpochMs)

    /**
     * Returns a valid x-cap-pass value, solving a fresh challenge if the
     * cached one has expired. `wasmBytes` is the raw contents of the site's
     * own assets/cap-hashwx.wasm (see Catflix.kt for how it's loaded).
     */
    suspend fun getPass(client: OkHttpClient, wasmBytes: ByteArray): String {
        cached?.let { (pass, exp) -> if (System.currentTimeMillis() < exp) return pass }

        val challengeReq = Request.Builder()
            .url("$EDGE_BASE/cap/$SITE_KEY/challenge")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()

        val challengeJson = client.newCall(challengeReq).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Cap challenge HTTP ${resp.code}")
            resp.body!!.string()
        }
        val challenge = challengeJson.parseAs<ChallengeResponse>()

        val solutions = challenge.challenges.map { entry ->
            solveHashwx(wasmBytes, entry.payload)
        }

        val redeemBody = RedeemRequest(challenge.token, solutions)
        val redeemReq = Request.Builder()
            .url("$EDGE_BASE/cap/$SITE_KEY/redeem")
            .post(
                Json.encodeToString(redeemBody)
                    .toRequestBody("application/json".toMediaType()),
            )
            .build()

        val redeemJson = client.newCall(redeemReq).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Cap redeem HTTP ${resp.code}")
            resp.body!!.string()
        }
        val redeem = redeemJson.parseAs<RedeemResponse>()
        if (!redeem.success || redeem.pass == null) {
            throw Exception("Cap redeem failed: ${redeem.error ?: "unknown"}")
        }

        val ttlMs = (redeem.ttl ?: 120L) * 1000L
        cached = redeem.pass to (System.currentTimeMillis() + ttlMs - 5_000L)
        return redeem.pass
    }

    /**
     * Brute-forces a nonce in [0, n) such that hashwx_exec(seed, nonce), read
     * as an unsigned 64-bit integer, is <= (2^64 - 1) / d.
     * This is a direct, interpreted-mode port of cap.js's own fallback path.
     */
    private fun solveHashwx(wasmBytes: ByteArray, payload: ChallengePayload): Long {
        val module = Parser.parse(wasmBytes)
        val instance = Instance.builder(module).build()

        // Interpreted mode: pass 0 so the module doesn't try to hand back a
        // per-challenge compiled submodule (the "compiled" fast path in
        // cap.js) — we only want the plain hashwx_exec(ctx, nonce) export.
        val ctx = instance.export("hashwx_alloc").apply(0L)[0]
        require(ctx > 0) { "hashwx_alloc failed" }

        val seedPtr = instance.export("hashwx_seed").apply(ctx)[0]
        val memory = instance.memory()

        val seedBytes = ByteArray(32) { i ->
            payload.c.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        memory.write(seedPtr.toInt(), seedBytes)
        instance.export("hashwx_make").apply(ctx, seedPtr)

        // target = floor((2^64 - 1) / d), as an unsigned 64-bit comparison
        val maxU64 = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE)
        val target = maxU64.divide(BigInteger.valueOf(payload.d))

        val exec = instance.export("hashwx_exec")
        var nonce = 0L
        while (nonce < payload.n) {
            val raw = exec.apply(ctx, nonce)[0]
            val unsigned = if (raw >= 0) BigInteger.valueOf(raw) else BigInteger.valueOf(raw).add(BigInteger.ONE.shiftLeft(64))
            if (unsigned <= target) return nonce
            nonce++
        }
        throw Exception("hashwx: no solution found in search space (n=${payload.n})")
    }
}
