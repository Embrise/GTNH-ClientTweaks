package gtnhclienttweaks.migration.merge;

public final class MergeResult {
    public final byte[] data;
    public final boolean changed;
    public final int addedCount;
    public final int secondaryAddedCount;
    public final String warning;

    public MergeResult(byte[] data, boolean changed, int addedCount, int secondaryAddedCount, String warning) {
        this.data = data;
        this.changed = changed;
        this.addedCount = addedCount;
        this.secondaryAddedCount = secondaryAddedCount;
        this.warning = warning;
    }
}
