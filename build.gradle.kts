plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.spotless)
    alias(libs.plugins.aboutlibraries.android) apply false
}

// Same setup as Google's own Compose apps (Now in Android, compose-samples): ktlint through
// Spotless, with the rule set tuned in .editorconfig. `./gradlew spotlessApply` formats,
// `./gradlew spotlessCheck` reports.
spotless {
    kotlin {
        target("app/src/**/*.kt")
        ktlint(libs.versions.ktlint.get()).editorConfigOverride(mapOf("android" to "true"))
        endWithNewline()
    }
    kotlinGradle {
        target("*.kts", "app/*.kts")
        ktlint(libs.versions.ktlint.get()).editorConfigOverride(mapOf("android" to "true"))
        endWithNewline()
    }
}
