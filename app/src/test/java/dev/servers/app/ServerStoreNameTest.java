package dev.servers.app;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ServerStoreNameTest {
    @Test public void rejectsReservedUpdateNames() {
        assertFalse(ServerStore.safeName(".update-backup-world"));
        assertFalse(ServerStore.safeName(".update-committed-world"));
        assertFalse(ServerStore.safeName("Bedrock:Test"));
        assertFalse(ServerStore.safeName("bad\nname"));
    }

    @Test public void acceptsNormalServerNames() {
        assertTrue(ServerStore.safeName("My Bedrock Server"));
        assertTrue(ServerStore.safeName("Java-1.21"));
    }
}
