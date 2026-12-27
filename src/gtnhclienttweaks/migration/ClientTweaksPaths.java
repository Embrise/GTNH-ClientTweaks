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
    public static Path temp(Path game) { return game.resolve("clienttweaks/temp"); }
    public static Path backups(Path game) { return game.resolve("clienttweaks/backups"); }

    // Keep automatic ZIP discovery for direct upgrades from 0.2.x through 0.4.x.
    // Existing 0.2.x player data may remain here.
    private static Path legacyPackages(Path game) { return game.resolve("gtnh-migration-exports"); }

    // 0.3.x still restores 0.2.x backups in place. Review together with added.tsv support.
    // Existing 0.2.x player data may remain here.
    private static Path legacyBackups(Path game) { return game.resolve("gtnh-migration-backups"); }

    public static List<Path> packageRoots(Path game) {
        return Arrays.asList(packages(game), legacyPackages(game));
    }

    public static List<Path> backupRoots(Path game) {
        return Arrays.asList(backups(game), legacyBackups(game));
    }
}
