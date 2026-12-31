import gtnhclienttweaks.gradle.GitVersion

plugins {
    id("com.gtnewhorizons.gtnhconvention") apply false
}

val identity = providers.of(GitVersion::class) {
    parameters.directory.set(layout.projectDirectory.asFile)
    parameters.bootstrapVersion.set(providers.gradleProperty("bootstrapVersion"))
    parameters.releaseTag.set(providers.gradleProperty("releaseTag"))
}.get()

version = identity
extra["modVersion"] = identity
apply(plugin = "com.gtnewhorizons.gtnhconvention")
