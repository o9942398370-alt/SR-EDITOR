package dev.servers.app;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class ServerLauncher {
    static final class LaunchSpec {
        final File workingDirectory;
        final String guestWorkingDirectory;
        final String command;
        final String kind;

        LaunchSpec(File workingDirectory, String guestWorkingDirectory, String command, String kind) {
            this.workingDirectory = workingDirectory;
            this.guestWorkingDirectory = guestWorkingDirectory;
            this.command = command;
            this.kind = kind;
        }
    }

    private static final int MAX_SEARCH_DEPTH = 8;

    private ServerLauncher() { }

    static LaunchSpec detect(File serverRoot) throws IOException {
        if (serverRoot == null || !serverRoot.isDirectory()) return null;
        File root = serverRoot.getCanonicalFile();

        File script = find(root, "start.sh", MAX_SEARCH_DEPTH);
        if (script != null) {
            File cwd = script.getParentFile().getCanonicalFile();
            return new LaunchSpec(cwd, guestPath(root, cwd), "exec /bin/bash ./start.sh", "start.sh");
        }

        File bedrock = find(root, "bedrock_server", MAX_SEARCH_DEPTH);
        if (bedrock != null) {
            File cwd = bedrock.getParentFile().getCanonicalFile();
            if (isX86_64Elf(bedrock)) {
                return new LaunchSpec(cwd, guestPath(root, cwd), "exec /usr/bin/box64 ./bedrock_server", "bedrock_server (Box64)");
            }
            return new LaunchSpec(cwd, guestPath(root, cwd), "chmod +x ./bedrock_server 2>/dev/null; LD_LIBRARY_PATH=. exec ./bedrock_server", "bedrock_server");
        }

        File jar = findFirstJar(root, MAX_SEARCH_DEPTH);
        if (jar != null) {
            File cwd = jar.getParentFile().getCanonicalFile();
            return new LaunchSpec(cwd, guestPath(root, cwd), "exec java -jar '" + shellQuote(jar.getName()) + "' nogui", "java -jar");
        }
        return null;
    }

    private static String guestPath(File root, File cwd) throws IOException {
        String relative = root.toPath().relativize(cwd.toPath()).toString().replace(File.separatorChar, '/');
        return relative.isEmpty() ? "/srv/server" : "/srv/server/" + relative;
    }

    private static File find(File root, String name, int maxDepth) throws IOException {
        File direct = new File(root, name);
        if (direct.isFile()) return direct.getCanonicalFile();
        if (maxDepth <= 0) return null;
        File[] children = root.listFiles(File::isDirectory);
        if (children == null) return null;
        List<File> ordered = new ArrayList<>();
        for (File child : children) {
            if (!skipDirectory(child.getName()) && !java.nio.file.Files.isSymbolicLink(child.toPath())) ordered.add(child);
        }
        ordered.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        for (File child : ordered) {
            File found = find(child, name, maxDepth - 1);
            if (found != null) return found;
        }
        return null;
    }

    private static File findFirstJar(File root, int maxDepth) throws IOException {
        File[] direct = root.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".jar"));
        if (direct != null && direct.length > 0) {
            java.util.Arrays.sort(direct, Comparator
                    .comparingInt((File file) -> jarPriority(file.getName()))
                    .thenComparing(Comparator.comparingLong(File::length).reversed())
                    .thenComparing(File::getName, String.CASE_INSENSITIVE_ORDER));
            return direct[0].getCanonicalFile();
        }
        if (maxDepth <= 0) return null;
        File[] children = root.listFiles(File::isDirectory);
        if (children == null) return null;
        List<File> ordered = new ArrayList<>();
        for (File child : children) {
            if (!skipDirectory(child.getName()) && !java.nio.file.Files.isSymbolicLink(child.toPath())) ordered.add(child);
        }
        ordered.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        for (File child : ordered) {
            File found = findFirstJar(child, maxDepth - 1);
            if (found != null) return found;
        }
        return null;
    }

    private static boolean skipDirectory(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals(".git") || lower.equals(".sr-editor") || lower.equals("worlds")
                || lower.equals("behavior_packs") || lower.equals("resource_packs")
                || lower.equals("logs") || lower.equals("plugins") || lower.equals("mods")
                || lower.equals("libraries") || lower.equals(".gradle") || lower.equals(".m2")
                || lower.equals("cache") || lower.equals(".cache");
    }

    private static int jarPriority(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        if (name.equals("server.jar")) return 0;
        if (name.equals("paper.jar")) return 1;
        if (name.equals("purpur.jar")) return 2;
        if (name.equals("folia.jar")) return 3;
        if (name.equals("pufferfish.jar")) return 4;
        if (name.equals("spigot.jar")) return 5;
        if (name.equals("fabric-server-launch.jar")) return 6;
        if (name.equals("quilt-server-launch.jar")) return 7;
        if (name.startsWith("neoforge-server")) return 8;
        if (name.startsWith("forge-server")) return 9;
        if (name.startsWith("minecraft_server")) return 10;
        return 100;
    }

    private static boolean isX86_64Elf(File file) {
        try (java.io.InputStream input = new java.io.FileInputStream(file)) {
            byte[] header = new byte[20];
            int offset = 0;
            while (offset < header.length) {
                int count = input.read(header, offset, header.length - offset);
                if (count < 0) return false;
                offset += count;
            }
            int machine = (header[18] & 0xff) | ((header[19] & 0xff) << 8);
            return header[0] == 0x7f && header[1] == 'E' && header[2] == 'L' && header[3] == 'F'
                    && header[4] == 2 && header[5] == 1 && machine == 62;
        } catch (IOException ignored) {
            return false;
        }
    }

    private static String shellQuote(String value) { return value.replace("'", "'\\''"); }
}
