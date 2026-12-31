package gtnhclienttweaks.migration.model;

import java.util.List;
import java.util.Set;

/** Only data that belongs to a migration feature, never unrelated optional fields. */
public sealed interface MigrationData permits MigrationData.Files, MigrationData.Settings,
        MigrationData.ResourcePack, MigrationData.PackSequence, MigrationData.Server,
        MigrationData.Journey, MigrationData.Prospecting, MigrationData.World {

    record Files() implements MigrationData {}

    record Settings(SettingsReview review, String summary) implements MigrationData {}

    record ResourcePack(int rank) implements MigrationData {}

    record PackSequence(List<String> active, List<String> targetActive, Set<String> targetExisting)
            implements MigrationData {
        public PackSequence {
            active = List.copyOf(active);
            targetActive = List.copyOf(targetActive);
            targetExisting = Set.copyOf(targetExisting);
        }
    }

    record Server(int index, String label) implements MigrationData {}
    record Journey(String worldId) implements MigrationData {}
    record Prospecting(String playerUuid) implements MigrationData {}

    record World(WorldSnapshot save, List<String> files) implements MigrationData {
        World(WorldSnapshot save) { this(save, List.copyOf(save.payload())); }
        World freeze() { return new World(save.snapshot(), files); }
    }
}