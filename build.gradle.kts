import gtnhclienttweaks.gradle.GitVersion
import gtnhclienttweaks.common.VersionRules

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

identity.snapshotBase()?.let { base ->
    tasks.named<Jar>("jar") {
        manifest.attributes(VersionRules.UPDATE_BASE_ATTRIBUTE to base)
    }
    tasks.named<Test>("productionJarTest") {
        systemProperty("snapshotBase", base)
    }
}
