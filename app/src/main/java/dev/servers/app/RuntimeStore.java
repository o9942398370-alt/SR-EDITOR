package dev.servers.app;

import android.content.Context;
import android.net.Uri;
import android.system.Os;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.tukaani.xz.XZInputStream;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.nio.file.Paths;

final class RuntimeStore {
    private final Context context;

    RuntimeStore(Context context) {
        this.context = context.getApplicationContext();
        recoverInterruptedInstall();
    }

    File rootfs() { return new File(context.getFilesDir(), "linux/rootfs"); }

    private void recoverInterruptedInstall() {
        File target = rootfs();
        File backup = new File(context.getFilesDir(), "linux/rootfs-backup");
        if (!target.exists() && backup.exists()) {
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            if (backup.renameTo(target)) return;
        }
        if (target.exists() && backup.exists()) ServerStore.deleteTree(backup);
    }

    boolean isReady() { return getMissingRequirements().isEmpty(); }

    java.util.List<String> getMissingRequirements() {
        java.util.List<String> missing = new java.util.ArrayList<>();
        File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
        requireFile(missing, new File(nativeDir, "libproot.so"), "Android PRoot host");
        requireFile(missing, new File(nativeDir, "libproot-loader.so"), "PRoot loader");
        File root = rootfs();
        File shell = new File(root, "bin/bash");
        if (!shell.isFile()) shell = new File(root, "usr/bin/bash");
        requireFile(missing, shell, "Linux Bash");
        File box64 = new File(root, "usr/bin/box64");
        requireFile(missing, box64, "ARM64 Box64");
        if (box64.isFile() && !isArm64Elf(box64)) missing.add("ARM64 Box64 executable");
        if (!new File(root, "usr/bin/java").isFile()) missing.add("Java runtime");
        File x86Libraries = new File(root, "usr/lib/box64-x86_64-linux-gnu");
        File[] libraryFiles = x86Libraries.listFiles();
        if (libraryFiles == null || libraryFiles.length < 10) missing.add("Box64 x86_64 compatibility libraries");
        return missing;
    }

    private static void requireFile(java.util.List<String> missing, File file, String label) {
        if (!file.isFile() || file.length() == 0) missing.add(label);
    }

    private static String readSmallText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[8192];
            int count = in.read(bytes);
            return count <= 0 ? "" : new String(bytes, 0, count, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    void installRootfsZip(Uri uri) throws IOException {
        File archive = new File(context.getCacheDir(), "linux-runtime.zip");
        File staging = new File(context.getCacheDir(), "linux-runtime-staging");
        File extracted = new File(context.getCacheDir(), "linux-rootfs-new");
        File target = rootfs();
        File backup = new File(context.getFilesDir(), "linux/rootfs-backup");
        ServerStore.deleteTree(staging);
        ServerStore.deleteTree(extracted);
        ServerStore.deleteTree(backup);
        if (!staging.mkdirs() || !extracted.mkdirs()) throw new IOException("Cannot create runtime staging folders");
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(archive)) {
            if (in == null) throw new IOException("Cannot open runtime archive");
            ServerStore.copy(in, out);
        }
        boolean backedUp = false;
        boolean activated = false;
        boolean completed = false;
        try {
            ServerStore.extractZip(archive, staging);
            File tarXz = findTarXz(staging);
            if (tarXz == null) throw new IOException("Runtime ZIP must contain rootfs.tar.xz");
            File manifest = findFile(staging, "runtime-manifest.json");
            if (manifest == null) throw new IOException("Runtime ZIP is missing runtime-manifest.json");
            validateRuntimeManifest(manifest, tarXz);
            extractTarXz(tarXz, extracted);
            File bash = new File(extracted, "bin/bash");
            if (!bash.isFile()) bash = new File(extracted, "usr/bin/bash");
            File box64 = new File(extracted, "usr/bin/box64");
            File java = new File(extracted, "usr/bin/java");
            File x86Libraries = new File(extracted, "usr/lib/box64-x86_64-linux-gnu");
            File[] x86LibraryFiles = x86Libraries.listFiles();
            if (!bash.isFile() || !box64.isFile() || !java.exists()
                    || x86LibraryFiles == null || x86LibraryFiles.length < 10) {
                throw new IOException("Runtime archive is missing Bash, Box64, Java or x86_64 compatibility libraries");
            }
            if (!isArm64Elf(box64)) throw new IOException("Box64 in the runtime is not an ARM64 Linux executable");
            File parent = target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("Cannot create Linux storage folder");
            if (target.exists()) {
                if (!target.renameTo(backup)) throw new IOException("Cannot back up the current Linux runtime");
                backedUp = true;
            }
            if (!extracted.renameTo(target)) throw new IOException("Cannot activate the new Linux runtime");
            activated = true;
            completed = true;
        } catch (IOException e) {
            if (activated && target.exists()) ServerStore.deleteTree(target);
            if (backedUp && backup.exists() && !backup.renameTo(target)) {
                throw new IOException("Installation failed and the previous runtime could not be restored", e);
            }
            throw e;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            archive.delete();
            ServerStore.deleteTree(staging);
            ServerStore.deleteTree(extracted);
            if (completed) ServerStore.deleteTree(backup);
        }
    }

    private static File findFile(File folder, String name) {
        File direct = new File(folder, name);
        if (direct.isFile()) return direct;
        File[] children = folder.listFiles(File::isDirectory);
        if (children != null) for (File child : children) {
            File found = findFile(child, name);
            if (found != null) return found;
        }
        return null;
    }

    private static void validateRuntimeManifest(File manifest, File rootfsArchive) throws IOException {
        try {
            String jsonText = readSmallText(manifest);
            org.json.JSONObject json = new org.json.JSONObject(jsonText);
            int format = json.optInt("format", 0);
            String architecture = json.optString("architecture", "");
            String box64Version = json.optString("box64_version", "").trim();
            String libraryBundle = json.optString("x86_library_bundle", "").trim();
            String expected = json.optString("rootfs_sha256", "").trim().toLowerCase(java.util.Locale.ROOT);
            if (format < 3 || !"arm64".equalsIgnoreCase(architecture) || box64Version.isEmpty()
                    || !libraryBundle.toLowerCase(java.util.Locale.ROOT).contains("ubuntu")
                    || expected.length() != 64) {
                throw new IOException("Unsupported or incomplete Linux runtime manifest; build the latest format-3 runtime ZIP");
            }
            String actual = sha256(rootfsArchive);
            if (!expected.equals(actual)) throw new IOException("Linux runtime checksum does not match its manifest");
        } catch (org.json.JSONException e) {
            throw new IOException("Invalid Linux runtime manifest", e);
        }
    }

    private static String sha256(File file) throws IOException {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(file)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            StringBuilder result = new StringBuilder(64);
            for (byte value : digest.digest()) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is unavailable", e);
        }
    }

    private static File findTarXz(File folder) {
        File[] files = folder.listFiles();
        if (files == null) return null;
        for (File file : files) {
            if (file.isFile() && (file.getName().equalsIgnoreCase("rootfs.tar.xz") || file.getName().toLowerCase().endsWith(".tar.xz"))) return file;
            if (file.isDirectory()) {
                File found = findTarXz(file);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void extractTarXz(File archive, File destination) throws IOException {
        Path root = destination.getCanonicalFile().toPath();
        byte[] buffer = new byte[32768];
        try (TarArchiveInputStream tar = new TarArchiveInputStream(new XZInputStream(new FileInputStream(archive)))) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextTarEntry()) != null) {
                String raw = entry.getName().replace('\\', '/');
                while (raw.startsWith("./")) raw = raw.substring(2);
                if (raw.isEmpty() || raw.equals(".")) continue;
                if (raw.startsWith("/") || raw.equals("..") || raw.startsWith("../") || raw.contains("/../")) {
                    throw new IOException("Unsafe Linux archive path: " + raw);
                }
                Path outPath = root.resolve(raw).normalize();
                if (!outPath.startsWith(root)) throw new IOException("Unsafe Linux archive path: " + raw);
                File out = outPath.toFile();
                File parent = out.getParentFile();
                ensureSafeParentChain(root, outPath.getParent());
                if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("Cannot create Linux folder");
                if (parent != null && !parent.getCanonicalFile().toPath().startsWith(root)) {
                    throw new IOException("Unsafe Linux archive parent: " + raw);
                }
                if (java.nio.file.Files.isSymbolicLink(outPath) && !entry.isSymbolicLink()) {
                    throw new IOException("Refusing to write through an existing Linux symlink: " + raw);
                }

                if (entry.isSymbolicLink()) {
                    String linkName = entry.getLinkName();
                    Path link = Paths.get(linkName);
                    Path actualTarget = link.isAbsolute()
                            ? root.resolve(link.toString().replaceFirst("^/", "")).normalize()
                            : outPath.getParent().resolve(link).normalize();
                    if (!actualTarget.startsWith(root) || !actualTarget.toFile().getCanonicalFile().toPath().startsWith(root)) {
                        throw new IOException("Unsafe Linux symlink: " + raw);
                    }
                    try { java.nio.file.Files.deleteIfExists(outPath); }
                    catch (Exception e) { throw new IOException("Cannot replace Linux symlink: " + raw, e); }
                    Path relativeTarget = outPath.getParent().relativize(actualTarget);
                    try { Os.symlink(relativeTarget.toString(), out.getAbsolutePath()); }
                    catch (Exception e) { throw new IOException("Cannot create Linux symlink: " + raw, e); }
                } else if (entry.isDirectory()) {
                    if (!out.isDirectory() && !out.mkdirs()) throw new IOException("Cannot create Linux directory: " + raw);
                    chmod(out, entry.getMode(), true);
                } else if (entry.isFile()) {
                    try (OutputStream stream = new FileOutputStream(out)) {
                        int n;
                        while ((n = tar.read(buffer)) != -1) stream.write(buffer, 0, n);
                    }
                    chmod(out, entry.getMode(), false);
                }
            }
        }
    }

    private static void ensureSafeParentChain(Path root, Path parent) throws IOException {
        if (parent == null) return;
        Path current = root;
        Path relative = root.relativize(parent.normalize());
        for (Path part : relative) {
            current = current.resolve(part);
            if (java.nio.file.Files.isSymbolicLink(current)) {
                throw new IOException("Linux archive parent is a symbolic link: " + current);
            }
            if (java.nio.file.Files.exists(current)
                    && !current.toRealPath().startsWith(root)) {
                throw new IOException("Linux archive parent escapes the root filesystem: " + current);
            }
        }
    }

    private static boolean isArm64Elf(File file) {
        try (InputStream in = new FileInputStream(file)) {
            byte[] header = new byte[20];
            int offset = 0;
            while (offset < header.length) {
                int count = in.read(header, offset, header.length - offset);
                if (count < 0) return false;
                offset += count;
            }
            int machine = (header[18] & 0xff) | ((header[19] & 0xff) << 8);
            return header[0] == 0x7f && header[1] == 'E' && header[2] == 'L' && header[3] == 'F'
                    && header[4] == 2 && header[5] == 1 && machine == 183;
        } catch (IOException ignored) { return false; }
    }

    private static void chmod(File file, int mode, boolean directory) throws IOException {
        // Keep the sticky bit on directories such as /tmp and /dev/shm, but do not
        // carry setuid/setgid bits from an imported rootfs archive.
        int safeMode = (mode & 0777) | (directory ? (mode & 01000) : 0);
        try { Os.chmod(file.getAbsolutePath(), safeMode); }
        catch (Exception e) { throw new IOException("Cannot restore Linux permissions: " + file.getName(), e); }
    }
}
