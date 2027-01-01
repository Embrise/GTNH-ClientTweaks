import gtnhclienttweaks.gradle.GitVersion

plugins {
    id("com.gtnewhorizons.gtnhconvention") apply false
}

val identity = providers.of(GitVersion::class) {
    parameters.directory.set(layout.projectDirectory.asFile)
    parameters.track.set(providers.gradleProperty("versionTrack"))
    parameters.bootstrapVersion.set(providers.gradleProperty("bootstrapVersion"))
    parameters.releaseTag.set(providers.gradleProperty("releaseTag"))
    parameters.mainlineAt.set(providers.gradleProperty("mainlineAt"))
}.get()

version = identity.version()
extra["gitIdentity"] = identity
extra["modVersion"] = version
apply(plugin = "com.gtnewhorizons.gtnhconvention")
