package com.hibernet.flfmod.nsum.bridge;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NSumGameInstallerTest {

    @Test
    void stashesUnregisteredVersionDirectory() throws Exception {
        Path root = Files.createTempDirectory("nsum-version-");
        Path version = root.resolve("HBNS-AUE-V3");
        Files.createDirectories(version.resolve(".NSUM"));
        Files.writeString(version.resolve(".NSUM/instance.json"), "{}");

        Path backup = NSumGameInstaller.stashUnregisteredVersion(version, "HBNS-AUE-V3");

        assertNotNull(backup);
        assertTrue(Files.isDirectory(backup));
        assertTrue(Files.notExists(version));
        assertTrue(Files.isRegularFile(backup.resolve(".NSUM/instance.json")));
    }

    @Test
    void keepsRegisteredVersionDirectory() throws Exception {
        Path root = Files.createTempDirectory("nsum-version-");
        Path version = root.resolve("1.21.1");
        Files.createDirectories(version);
        Files.writeString(version.resolve("1.21.1.json"), "{}");

        assertNull(NSumGameInstaller.stashUnregisteredVersion(version, "1.21.1"));
        assertTrue(Files.isDirectory(version));
    }
}
