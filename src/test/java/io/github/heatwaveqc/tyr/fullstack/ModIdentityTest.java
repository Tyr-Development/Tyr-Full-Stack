package io.github.heatwaveqc.tyr.fullstack;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ModIdentityTest {
    @Test void identityIsValid() {
        assertEquals("tyr_full_stack", ModIdentity.ID);
        assertEquals(ModIdentity.ID, TyrMod.class.getAnnotation(net.neoforged.fml.common.Mod.class).value());
    }

    @Test void generatedNativeMetadataMatchesEntrypoint() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/META-INF/neoforge.mods.toml")) {
            assertNotNull(stream, "Generated native metadata must be on the runtime classpath");
            String metadata = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(metadata.contains("modId=\"" + ModIdentity.ID + "\""));
            assertTrue(metadata.contains("license=\"MIT\""));
            assertTrue(metadata.contains("displayName=\"Tyr Full Stack\""));
            assertTrue(metadata.contains("[[dependencies.tyr_full_stack]]"));
            assertFalse(metadata.contains("tyr_template"));
            assertFalse(metadata.contains("$" + "{mod_id}"));
        }
    }
}
