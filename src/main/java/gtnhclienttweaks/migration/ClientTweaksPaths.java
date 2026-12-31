package gtnhclienttweaks.migration;

import java.nio.file.Path;

/** Instance-local locations. Discovery never creates directories. */
public final class ClientTweaksPaths {
    private ClientTweaksPaths() {}

    public static Path data(Path game) { return game.resolve("clienttweaks"); }
    public static Path packages(Path game) { return data(game).resolve("exports"); }
    public static Path backups(Path game) { return data(game).resolve("restore-points"); }
    public static Path temp(Path game) { return data(game).resolve("staging"); }
    public static Path cache(Path game) { return data(game).resolve("index"); }
    public static Path knownClients(Path game) { return cache(game).resolve("instances.json"); }
}
