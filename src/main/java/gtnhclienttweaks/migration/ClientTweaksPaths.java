package gtnhclienttweaks.migration;

import java.nio.file.Path;

/** Resolve paths without creating directories during discovery or preview. */
public final class ClientTweaksPaths {
    private ClientTweaksPaths() {}

    public static Path packages(Path game) { return data(game).resolve("packages"); }
    public static Path data(Path game) { return game.resolve("GTNH-ClientTweaks"); }
    public static Path cache(Path game) { return data(game).resolve("cache"); }
    public static Path knownClients(Path game) { return cache(game).resolve("known-instances.json"); }
    public static Path temp(Path game) { return data(game).resolve("temp"); }
    public static Path backups(Path game) { return data(game).resolve("backups"); }
}
