package com.hibernet.flfmod.nsum.bridge;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NSumModValidatorTest {

    @Test
    void quarantinesNonZipJar() throws Exception {
        Path root = Files.createTempDirectory("nsum-mods-");
        Path mods = root.resolve("mods");
        Files.createDirectories(mods);
        Path broken = mods.resolve("plain.jar");
        Files.writeString(broken, "PLAINJAR-E2E");

        Path valid = mods.resolve("valid.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(valid))) {
            zip.putNextEntry(new ZipEntry("fabric.mod.json"));
            zip.write("{}".getBytes());
            zip.closeEntry();
        }

        List<String> lines = new ArrayList<>();
        int moved = NSumModValidator.quarantine(root, lines::add);

        assertEquals(1, moved);
        assertFalse(Files.exists(broken));
        assertTrue(Files.isRegularFile(root.resolve("mods-invalid/plain.jar")));
        assertTrue(Files.isRegularFile(valid));
        assertFalse(lines.isEmpty());
    }

    @Test
    void detectsTruncatedJar() throws Exception {
        Path root = Files.createTempDirectory("nsum-mods-");
        Path mods = root.resolve("mods");
        Files.createDirectories(mods);
        Path truncated = mods.resolve("truncated.jar");
        Files.write(truncated, new byte[]{'P', 'K', 3, 4, 0, 0});

        assertFalse(NSumModValidator.validJar(truncated));
    }
}
