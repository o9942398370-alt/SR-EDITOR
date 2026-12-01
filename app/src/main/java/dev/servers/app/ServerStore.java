package dev.servers.app;

import android.content.Context;
import android.net.Uri;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class ServerStore {
    private final Context context;
    private final File root;

    ServerStore(Context context) {
        this.context = context.getApplicationContext();
        this.root = new File(context.getFilesDir(), "servers");
        if (!root.exists() && !root.mkdirs()) throw new IllegalStateException("Cannot create server storage");
        recoverInterruptedUpdates();
    }

    private void recoverInterruptedUpdates() {
        File[] children = root.listFiles();
        if (children == null) return;
        for (File child : children) {
            String backupPrefix = ".update-backup-";
            String markerPrefix = ".update-committed-";
            if (child.getName().startsWith(backupPrefix) && child.isDirectory()) {
                String originalName = child.getName().substring(backupPrefix.length());
                if (!safeName(originalName)) continue;
                File original = new File(root, originalName);
                File marker = new File(root, markerPrefix + originalName);
                if (marker.isFile() && original.isDirectory()) {
                    deleteTree(child);
                    //noinspection ResultOfMethodCallIgnored
                    marker.delete();
                } else {
                    deleteTree(original);
                    if (child.renameTo(original)) {
                        //noinspection ResultOfMethodCallIgnored
                        marker.delete();
                    }
                }
            } else if (child.getName().startsWith(markerPrefix) && child.isFile()) {
                String originalName = child.getName().substring(markerPrefix.length());
                File backup = new File(root, backupPrefix + originalName);
                if (!backup.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    child.delete();
                }
            }
        }
    }

    File root() { return root; }

    List<File> list() {
        File[] children = root.listFiles(File::isDirectory);
        if (children == null) return Collections.emptyList();
        List<File> result = new ArrayList<>();
        for (File child : children) {
            if (!child.getName().startsWith(".update-backup-")) result.add(child);
        }
        result.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    File get(String name) {
        if (!safeName(name)) return null;
        File file = new File(root, name);
        try {
            if (!file.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator)) return null;
        } catch (IOException e) { return null; }
        return file;
    }

    File importZip(Uri uri, String displayName) throws IOException {
        String name = baseName(displayName);
        File destination = uniqueDirectory(name);
        File temp = new File(context.getCacheDir(), "server-import.zip");
        try {
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(temp)) {
                if (in == null) throw new IOException("Cannot open archive");
                copy(in, out);
            }
            extractZip(temp, destination);
            flattenSingleRoot(destination);
            markLaunchFiles(destination);
            if (!hasLaunchTarget(destination)) throw new IOException("No start.sh, bedrock_server or .jar found");
            return destination;
        } catch (IOException e) {
            deleteTree(destination);
            throw e;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    File importFolder(Uri treeUri, String folderName) throws IOException {
        DocumentFile source = DocumentFile.fromTreeUri(context, treeUri);
        if (source == null || !source.isDirectory()) throw new IOException("Invalid folder");
        String name = safeName(folderName) ? folderName : "Server";
        File destination = uniqueDirectory(name);
        try {
            copyDocument(source, destination);
            markLaunchFiles(destination);
            if (!hasLaunchTarget(destination)) throw new IOException("No start.sh, bedrock_server or .jar found");
            return destination;
        } catch (IOException e) {
            deleteTree(destination);
            throw e;
        }
    }

    void updateFromZip(String serverName, Uri uri, String displayName) throws IOException {
        recoverInterruptedUpdates();
        File target = get(serverName);
        if (target == null || !target.isDirectory()) throw new IOException("Server not found");
        File temp = new File(context.getCacheDir(), "server-update.zip");
        File staging = new File(context.getCacheDir(), "server-update-stage");
        File backup = new File(root, ".update-backup-" + serverName);
        File committed = new File(root, ".update-committed-" + serverName);
        String[] preserve = {"worlds", "server.properties", "allowlist.json", "permissions.json",
                "whitelist.json", "ops.json", "banned-ips.json", "banned-players.json", "server.log"};
        deleteTree(staging);
        deleteTree(backup);
        //noinspection ResultOfMethodCallIgnored
        committed.delete();
        //noinspection ResultOfMethodCallIgnored
        temp.delete();
        if (!staging.mkdirs()) throw new IOException("Cannot create update staging folder");
        boolean originalMoved = false;
        boolean replacementReady = false;
        try {
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(temp)) {
                if (in == null) throw new IOException("Cannot open update archive");
                copy(in, out);
            }
            extractZip(temp, staging);
            flattenSingleRoot(staging);
            markLaunchFiles(staging);
            if (!hasLaunchTarget(staging)) throw new IOException("Update archive contains no supported server launcher");

            if (!target.renameTo(backup)) throw new IOException("Cannot create a rollback copy of the current server");
            originalMoved = true;
            if (!staging.renameTo(target)) copyFileOrTree(staging, target);
            if (!target.isDirectory()) throw new IOException("Cannot activate the updated server files");
            replacementReady = true;

            for (String entry : preserve) {
                File saved = new File(backup, entry);
                if (!saved.exists()) continue;
                File current = new File(target, entry);
                deleteTree(current);
                copyFileOrTree(saved, current);
            }
            markLaunchFiles(target);
            if (!hasLaunchTarget(target)) throw new IOException("Updated server has no usable launcher after preserving data");
            try (FileOutputStream marker = new FileOutputStream(committed, false)) {
                marker.write(serverName.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                marker.flush();
                marker.getFD().sync();
            }
            originalMoved = false;
            deleteTree(backup);
            if (!backup.exists()) {
                //noinspection ResultOfMethodCallIgnored
                committed.delete();
            }
        } catch (IOException e) {
            if (originalMoved) {
                if (replacementReady || target.exists()) deleteTree(target);
                if (!backup.renameTo(target)) {
                    throw new IOException("Server update failed and the original files could not be restored from backup", e);
                }
                originalMoved = false;
            }
            throw e;
        } finally {
            deleteTree(staging);
            if (!originalMoved) {
                deleteTree(backup);
                if (!backup.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    committed.delete();
                }
            }
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    static boolean hasLaunchTarget(File folder) {
        try { return ServerLauncher.detect(folder) != null; }
        catch (IOException ignored) { return false; }
    }

    static void extractZip(File archive, File destination) throws IOException {
        String base = destination.getCanonicalPath() + File.separator;
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(archive))) {
            ZipEntry entry;
            byte[] buffer = new byte[32768];
            while ((entry = zip.getNextEntry()) != null) {
                String relative = entry.getName().replace('\\', '/');
                while (relative.startsWith("./")) relative = relative.substring(2);
                if (relative.isEmpty() || relative.equals(".")) {
                    zip.closeEntry();
                    continue;
                }
                if (relative.startsWith("/") || relative.equals("..") || relative.startsWith("../")
                        || relative.contains("/../") || relative.endsWith("/..") || relative.matches("^[A-Za-z]:.*")) {
                    throw new IOException("Unsafe archive path: " + relative);
                }
                File out = new File(destination, relative);
                String canonical = out.getCanonicalPath();
                if (!canonical.startsWith(base)) throw new IOException("Unsafe archive path");
                if (entry.isDirectory()) {
                    if (!out.isDirectory() && !out.mkdirs()) throw new IOException("Cannot create folder " + relative);
                } else {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("Cannot create folder");
                    try (OutputStream stream = new FileOutputStream(out)) {
                        int n;
                        while ((n = zip.read(buffer)) != -1) stream.write(buffer, 0, n);
                    }
                }
                zip.closeEntry();
            }
        }
    }

    private void flattenSingleRoot(File folder) throws IOException {
        File[] entries = folder.listFiles();
        if (entries == null || entries.length != 1 || !entries[0].isDirectory()) return;
        File inner = entries[0];
        File[] nested = inner.listFiles();
        if (nested == null) return;
        for (File child : nested) {
            File target = new File(folder, child.getName());
            if (!child.renameTo(target)) copyFileOrTree(child, target);
        }
        deleteTree(inner);
    }




    private static void markLaunchFiles(File folder) {
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (java.nio.file.Files.isSymbolicLink(file.toPath())) continue;
            if (file.isDirectory()) {
                markLaunchFiles(file);
                continue;
            }
            if (!file.isFile()) continue;
            String lower = file.getName().toLowerCase();
            boolean executable = lower.endsWith(".sh") || hasExecutableHeader(file);
            if (executable) {
                // SAF and Java ZIP extraction do not preserve Unix execute bits.
                // Restore them for scripts and Linux ELF executables only.
                //noinspection ResultOfMethodCallIgnored
                file.setExecutable(true, false);
            }
        }
    }

    private static boolean hasExecutableHeader(File file) {
        try (InputStream in = new FileInputStream(file)) {
            int a = in.read();
            int b = in.read();
            int c = in.read();
            int d = in.read();
            return (a == 0x7f && b == 'E' && c == 'L' && d == 'F') || (a == '#' && b == '!');
        } catch (IOException ignored) {
            return false;
        }
    }

    private File uniqueDirectory(String name) throws IOException {
        String clean = safeName(name) ? name : "Server";
        File destination = new File(root, clean);
        int suffix = 2;
        while (destination.exists()) destination = new File(root, clean + " " + suffix++);
        if (!destination.mkdirs()) throw new IOException("Cannot create server folder");
        return destination;
    }

    private static String baseName(String value) {
        if (value == null || value.trim().isEmpty()) return "Server";
        String n = value.replace('\\', '/');
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = n.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        return n.isEmpty() ? "Server" : n;
    }

    static boolean safeName(String name) {
        if (name == null || name.isEmpty() || name.equals(".") || name.equals("..")
                || name.contains("/") || name.contains("\\") || name.contains(":")) return false;
        for (int i = 0; i < name.length(); i++) {
            if (Character.isISOControl(name.charAt(i))) return false;
        }
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return !lower.startsWith(".update-backup-") && !lower.startsWith(".update-committed-");
    }

    private void copyDocument(DocumentFile source, File target) throws IOException {
        if (!target.exists() && !target.mkdirs()) throw new IOException("Cannot create folder");
        for (DocumentFile item : source.listFiles()) {
            String name = item.getName();
            if (!safeName(name)) continue;
            File out = new File(target, name);
            if (item.isDirectory()) copyDocument(item, out);
            else {
                try (InputStream in = context.getContentResolver().openInputStream(item.getUri());
                     OutputStream stream = new FileOutputStream(out)) {
                    if (in == null) throw new IOException("Cannot read " + name);
                    copy(in, stream);
                }
            }
        }
    }

    static void copyFileOrTree(File source, File target) throws IOException {
        if (source.isDirectory()) {
            if (!target.exists() && !target.mkdirs()) throw new IOException("Cannot create folder");
            File[] children = source.listFiles();
            if (children != null) for (File child : children) copyFileOrTree(child, new File(target, child.getName()));
        } else {
            File parent = target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("Cannot create folder");
            try (InputStream in = new FileInputStream(source); OutputStream out = new FileOutputStream(target)) { copy(in, out); }
        }
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[32768];
        int n;
        while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
    }

    static void deleteTree(File f) {
        if (f == null || (!f.exists() && !java.nio.file.Files.isSymbolicLink(f.toPath()))) return;
        if (!java.nio.file.Files.isSymbolicLink(f.toPath()) && f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
