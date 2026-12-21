package gtnhclienttweaks.migration;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/** Resolve paths without creating directories during discovery or preview. */
public final class ClientTweaksPaths {
    private ClientTweaksPaths() {}

    public static Path packages(Path game) { return game.resolve("clienttweaks/packages"); }
    public static Path data(Path game) { return game.resolve("clienttweaks"); }
    public static Path cache(Path game) { return data(game).resolve("cache"); }
    public static Path knownClients(Path game) { return cache(game).resolve("known-instances.json"); }
    public static Path archivedKnownClients(Path game) { return cache(game).resolve("known-instances.legacy.json"); }

    // STORAGE_REVIEW 0.4.0
    public static Path legacyKnownClients(Path game) { return data(game).resolve("known-instances.json"); }
    public static Path temp(Path game) { return game.resolve("clienttweaks/temp"); }
    public static Path backups(Path game) { return game.resolve("clienttweaks/backups"); }

    // Discover 0.2.1 and earlier data in place. Never move or delete it.
    // STORAGE_REVIEW 0.4.0
    private static Path legacyPackages(Path game) { return game.resolve("gtnh-migration-exports"); }

    // STORAGE_REVIEW 0.4.0
    private static Path legacyBackups(Path game) { return game.resolve("gtnh-migration-backups"); }

    public static List<Path> packageRoots(Path game) {
        return Arrays.asList(packages(game), legacyPackages(game));
    }

    public static List<Path> backupRoots(Path game) {
        return Arrays.asList(backups(game), legacyBackups(game));
    }
}
