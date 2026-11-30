import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

yuzono {
    name = "Catflix"
    versionCode = 2
    contentWarning = ContentWarning.MIXED
    libVersion = "16"

    source {
        lang = "en"
        baseUrl = "https://catflix.mov"
    }

    deeplink {
        path("/..*")
    }
}

dependencies {
    implementation("com.dylibso.chicory:runtime:1.7.5")
}

android {
    defaultConfig {
        minSdk = 26
    }
}
