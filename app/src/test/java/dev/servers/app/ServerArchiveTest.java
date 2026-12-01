package dev.servers.app;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ServerArchiveTest {
    @Test public void acceptsConventionalDotRootEntries() throws Exception {
        File root = Files.createTempDirectory("sr-editor-zip-root").toFile();
        File archive = new File(root, "input.zip");
        File extracted = new File(root, "out");
        try {
            try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(archive))) {
                zip.putNextEntry(new ZipEntry("./"));
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("./server/start.sh"));
                zip.write("#!/bin/bash\\necho ready\\n".getBytes("UTF-8"));
                zip.closeEntry();
            }
            assertTrue(extracted.mkdirs());
            ServerStore.extractZip(archive, extracted);
            assertTrue(new File(extracted, "server/start.sh").isFile());
        } finally {
            ServerStore.deleteTree(root);
        }
    }

    @Test public void rejectsParentTraversalEntries() throws Exception {
        File root = Files.createTempDirectory("sr-editor-zip-traversal").toFile();
        File archive = new File(root, "input.zip");
        File extracted = new File(root, "out");
        try {
            try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(archive))) {
                zip.putNextEntry(new ZipEntry("../escape.txt"));
                zip.write("bad".getBytes("UTF-8"));
                zip.closeEntry();
            }
            assertTrue(extracted.mkdirs());
            try {
                ServerStore.extractZip(archive, extracted);
                fail("Archive traversal should be rejected");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("Unsafe archive path"));
            }
            assertEquals(false, new File(root, "escape.txt").exists());
        } finally {
            ServerStore.deleteTree(root);
        }
    }
}
