import gtnhclienttweaks.gradle.GitVersion

plugins {
    id("com.gtnewhorizons.gtnhconvention") apply false
}

val identity = providers.of(GitVersion::class) {
    parameters.directory.set(layout.projectDirectory.asFile)
    parameters.track.set(providers.gradleProperty("versionTrack"))
    parameters.bootstrapVersion.set(providers.gradleProperty("bootstrapVersion"))
    parameters.releaseTag.set(providers.gradleProperty("releaseTag"))
}.get()

version = identity.version()
extra["modVersion"] = version
apply(plugin = "com.gtnewhorizons.gtnhconvention")

identity.snapshotBase()?.let { base ->
    tasks.named<Jar>("jar") {
        manifest.attributes("GTNH-Update-Base" to base)
    }
}
