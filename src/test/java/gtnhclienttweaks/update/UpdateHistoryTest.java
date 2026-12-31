package gtnhclienttweaks.update;

import java.util.ArrayList;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static gtnhclienttweaks.update.UpdateTest.*;

class UpdateHistoryTest {
    @Test void oneHistoryServesStableAndSameRoundPreviewNotes() {
        String json = feed(entry("2.9-0.5.1+rev1"), entry("2.9-0.5.2-beta2")).replace("\"history\":{}",
            "\"history\":{\"2.9-0.5.1\":\"Stable\",\"2.9-0.5.2-beta1\":\"Beta\",\"2.9-0.5.1-pre1\":\"Earlier cycle\"}");
        UpdateFeed feed = parse(json);
        String current = "2.9-0.5.0";
        assertEquals(Arrays.asList("2.9-0.5.1+rev1", "2.9-0.5.1"),
            new ArrayList<>(new UpdateOffer(feed.stable(), feed).notesSince(current).keySet()));
        assertEquals(Arrays.asList("2.9-0.5.2-beta2", "2.9-0.5.2-beta1", "2.9-0.5.1+rev1", "2.9-0.5.1"),
            new ArrayList<>(new UpdateOffer(feed.prerelease(), feed).notesSince(current).keySet()));
        for (String bad : Arrays.asList("2.8-0.5.1", "2.9-0.5.1+rev1", "0.5.1", "2.9/v0.5.1"))
            assertThrows(IllegalArgumentException.class, () -> parse(json.replace("\"2.9-0.5.1\"", "\"" + bad + "\"")));
    }
}
