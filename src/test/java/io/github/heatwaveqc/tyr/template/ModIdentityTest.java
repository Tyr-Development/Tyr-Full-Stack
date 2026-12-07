package io.github.heatwaveqc.tyr.template;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ModIdentityTest {
    @Test void identityIsValid() {
        assertTrue(ModIdentity.ID.matches("[a-z][a-z0-9_]+"));
    }

    @Test void generatedNativeMetadataMatchesEntrypoint() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/META-INF/neoforge.mods.toml")) {
            assertNotNull(stream, "Generated native metadata must be on the runtime classpath");
            String metadata = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(metadata.contains("modId=\"" + ModIdentity.ID + "\""));
            assertTrue(metadata.contains("license=\"MIT\""));
            assertFalse(metadata.contains("$" + "{mod_id}"));
        }
    }
}
