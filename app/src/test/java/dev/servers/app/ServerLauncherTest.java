package dev.servers.app;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class ServerLauncherTest {
    @Test public void findsRootStartScriptFirst() throws Exception {
        File root = Files.createTempDirectory("sr-editor-root").toFile();
        try {
            Files.createFile(new File(root, "server.jar").toPath());
            Files.createFile(new File(root, "start.sh").toPath());
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("start.sh", spec.kind);
            assertEquals("/srv/server", spec.guestWorkingDirectory);
        } finally {
            deleteTree(root);
        }
    }

    @Test public void findsNestedStartScript() throws Exception {
        File root = Files.createTempDirectory("sr-editor-nested").toFile();
        try {
            File nested = new File(root, "server-files");
            assertEquals(true, nested.mkdirs());
            Files.createFile(new File(nested, "start.sh").toPath());
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("start.sh", spec.kind);
            assertEquals("/srv/server/server-files", spec.guestWorkingDirectory);
        } finally {
            deleteTree(root);
        }
    }

    @Test public void findsNestedJavaServerJar() throws Exception {
        File root = Files.createTempDirectory("sr-editor-jar").toFile();
        try {
            File nested = new File(root, "runtime");
            assertEquals(true, nested.mkdirs());
            Files.createFile(new File(nested, "paper.jar").toPath());
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("java -jar", spec.kind);
            assertEquals("/srv/server/runtime", spec.guestWorkingDirectory);
        } finally {
            deleteTree(root);
        }
    }

    @Test public void prefersNamedServerJarOverArbitraryJar() throws Exception {
        File root = Files.createTempDirectory("sr-editor-jar-priority").toFile();
        try {
            Files.createFile(new File(root, "a-library.jar").toPath());
            Files.createFile(new File(root, "paper.jar").toPath());
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("exec java -jar 'paper.jar' nogui", spec.command);
        } finally {
            deleteTree(root);
        }
    }


    @Test public void prefersLargestUnrecognizedJarOverTinyLibraries() throws Exception {
        File root = Files.createTempDirectory("sr-editor-largest-jar").toFile();
        try {
            Files.write(new File(root, "a-library.jar").toPath(), new byte[8]);
            Files.write(new File(root, "server-runtime.jar").toPath(), new byte[128]);
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("exec java -jar 'server-runtime.jar' nogui", spec.command);
        } finally {
            deleteTree(root);
        }
    }

    @Test public void findsStartScriptEightLevelsDeep() throws Exception {
        File root = Files.createTempDirectory("sr-editor-deep-start").toFile();
        try {
            File nested = root;
            for (int i = 0; i < 8; i++) {
                nested = new File(nested, "level-" + i);
                assertEquals(true, nested.mkdirs());
            }
            Files.createFile(new File(nested, "start.sh").toPath());
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("start.sh", spec.kind);
            assertEquals("/srv/server/level-0/level-1/level-2/level-3/level-4/level-5/level-6/level-7", spec.guestWorkingDirectory);
        } finally {
            deleteTree(root);
        }
    }

    @Test public void escapesQuotesInJarFilename() throws Exception {
        File root = Files.createTempDirectory("sr-editor-quoted-jar").toFile();
        try {
            Files.createFile(new File(root, "server's file.jar").toPath());
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("exec java -jar 'server'\\''s file.jar' nogui", spec.command);
        } finally {
            deleteTree(root);
        }
    }

    @Test public void findsNestedBedrockExecutableWhenNoScriptExists() throws Exception {
        File root = Files.createTempDirectory("sr-editor-bedrock").toFile();
        try {
            File nested = new File(root, "bedrock-server");
            assertEquals(true, nested.mkdirs());
            Files.createFile(new File(nested, "bedrock_server").toPath());
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("bedrock_server", spec.kind);
            assertEquals("/srv/server/bedrock-server", spec.guestWorkingDirectory);
        } finally {
            deleteTree(root);
        }
    }


    @Test public void usesBox64ForX86_64BedrockBinary() throws Exception {
        File root = Files.createTempDirectory("sr-editor-x86-bedrock").toFile();
        try {
            File binary = new File(root, "bedrock_server");
            byte[] header = new byte[64];
            header[0] = 0x7f; header[1] = 'E'; header[2] = 'L'; header[3] = 'F';
            header[4] = 2; header[5] = 1; header[18] = 62;
            Files.write(binary.toPath(), header);
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("bedrock_server (Box64)", spec.kind);
            assertEquals("exec /usr/bin/box64 ./bedrock_server", spec.command);
        } finally {
            deleteTree(root);
        }
    }

    @Test public void keepsArm64BedrockBinaryNative() throws Exception {
        File root = Files.createTempDirectory("sr-editor-arm-bedrock").toFile();
        try {
            File binary = new File(root, "bedrock_server");
            byte[] header = new byte[64];
            header[0] = 0x7f; header[1] = 'E'; header[2] = 'L'; header[3] = 'F';
            header[4] = 2; header[5] = 1; header[18] = (byte) 183;
            Files.write(binary.toPath(), header);
            ServerLauncher.LaunchSpec spec = ServerLauncher.detect(root);
            assertNotNull(spec);
            assertEquals("bedrock_server", spec.kind);
            assertEquals(true, spec.command.contains("exec ./bedrock_server"));
        } finally {
            deleteTree(root);
        }
    }

    @Test public void ignoresPluginAndWorldFoldersWhenSearching() throws Exception {
        File root = Files.createTempDirectory("sr-editor-skip").toFile();
        try {
            File plugins = new File(root, "plugins");
            assertEquals(true, plugins.mkdirs());
            Files.createFile(new File(plugins, "start.sh").toPath());
            assertEquals(null, ServerLauncher.detect(root));
        } finally {
            deleteTree(root);
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }

}
