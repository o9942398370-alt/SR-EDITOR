package dev.servers.app;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipInputStream;

final class PackStore {
    static final class PackInfo {
        final File folder;
        final String name;
        final String uuid;
        final int[] version;
        final boolean behavior;
        final boolean resource;
        PackInfo(File folder, String name, String uuid, int[] version, boolean behavior, boolean resource) {
            this.folder = folder; this.name = name; this.uuid = uuid; this.version = version;
            this.behavior = behavior; this.resource = resource;
        }
    }

    private final Context context;
    private final File packsDir;

    PackStore(Context context) {
        this.context = context.getApplicationContext();
        this.packsDir = new File(context.getFilesDir(), "packs");
        if (!packsDir.exists()) packsDir.mkdirs();
    }

    List<PackInfo> list() {
        List<PackInfo> result = new ArrayList<>();
        File[] children = packsDir.listFiles(File::isDirectory);
        if (children == null) return result;
        for (File folder : children) {
            File manifest = findManifest(folder, 5);
            if (manifest == null) continue;
            try { result.add(readPack(folder, manifest)); } catch (Exception ignored) { }
        }
        return result;
    }

    List<PackInfo> importArchive(Uri uri, String filename) throws IOException {
        File staging = new File(context.getCacheDir(), "pack-import");
        File archive = new File(context.getCacheDir(), "pack-import.zip");
        ServerStore.deleteTree(staging);
        //noinspection ResultOfMethodCallIgnored
        archive.delete();
        if (!staging.mkdirs()) throw new IOException("Cannot create staging folder");
        List<File> installedFolders = new ArrayList<>();
        try {
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(archive)) {
                if (in == null) throw new IOException("Cannot open pack archive");
                ServerStore.copy(in, out);
            }
            ServerStore.extractZip(archive, staging);
            extractEmbeddedMcpackArchives(staging);
            List<File> manifests = findManifests(staging, 8);
            if (manifests.isEmpty()) throw new IOException("manifest.json was not found");

            List<PackInfo> parsed = new ArrayList<>();
            for (File manifest : manifests) {
                File sourceRoot = manifest.getParentFile();
                try { parsed.add(readPack(sourceRoot, manifest)); }
                catch (JSONException e) { throw new IOException("Invalid pack manifest: " + manifest.getPath(), e); }
            }

            String archiveBase = cleanArchiveName(filename);
            List<PackInfo> result = new ArrayList<>();
            for (int i = 0; i < manifests.size(); i++) {
                PackInfo info = parsed.get(i);
                String folderName = parsed.size() == 1 ? archiveBase : info.name;
                if (folderName == null || folderName.trim().isEmpty()) folderName = "Pack";
                folderName = folderName.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
                if (folderName.isEmpty() || folderName.equals(".") || folderName.equals("..")) folderName = "Pack";
                File target = uniquePackDirectory(folderName);
                installedFolders.add(target);
                ServerStore.copyFileOrTree(manifests.get(i).getParentFile(), target);
                File finalManifest = new File(target, "manifest.json");
                if (!finalManifest.isFile()) throw new IOException("Imported pack manifest was lost during copy");
                try { result.add(readPack(target, finalManifest)); }
                catch (JSONException e) { throw new IOException("Imported pack manifest became unreadable", e); }
            }
            return result;
        } catch (IOException e) {
            for (File folder : installedFolders) ServerStore.deleteTree(folder);
            throw e;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            archive.delete();
            ServerStore.deleteTree(staging);
        }
    }

    private File uniquePackDirectory(String requestedName) throws IOException {
        File target = new File(packsDir, requestedName);
        int suffix = 2;
        while (target.exists()) target = new File(packsDir, requestedName + " " + suffix++);
        if (!target.mkdirs()) throw new IOException("Cannot create pack storage folder");
        return target;
    }

    private static String cleanArchiveName(String value) {
        if (value == null || value.trim().isEmpty()) return "Pack";
        String name = value.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        for (String extension : new String[]{".mcaddon", ".mcpack", ".zip"}) {
            if (lower.endsWith(extension)) {
                name = name.substring(0, name.length() - extension.length());
                break;
            }
        }
        return name.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
    }

    void install(PackInfo pack, File server) throws IOException {
        File properties = new File(server, "server.properties");
        String levelName = "Bedrock level";
        if (properties.isFile()) {
            for (String line : readText(properties).split("\\r?\\n")) {
                if (line.startsWith("level-name=")) {
                    levelName = line.substring("level-name=".length()).trim();
                    break;
                }
            }
        }
        File worlds = new File(server, "worlds");
        File world = new File(worlds, levelName);
        try {
            if (!world.getCanonicalPath().startsWith(worlds.getCanonicalPath() + File.separator)) {
                throw new IOException("Invalid world folder path");
            }
        } catch (IOException e) {
            throw new IOException("Invalid world folder path", e);
        }
        if (!world.isDirectory()) throw new IOException("World folder was not found: " + levelName);
        File manifest = findManifest(pack.folder, 5);
        if (manifest == null) throw new IOException("manifest.json was not found");
        File sourceRoot = manifest.getParentFile();
        if (!pack.behavior && !pack.resource) throw new IOException("Unsupported pack module type");
        if (pack.behavior) installCategory(pack, sourceRoot, world, true);
        if (pack.resource) installCategory(pack, sourceRoot, world, false);
    }

    private void installCategory(PackInfo pack, File sourceRoot, File world, boolean behavior) throws IOException {
        String category = behavior ? "behavior_packs" : "resource_packs";
        File packs = new File(world, category);
        if (!packs.exists() && !packs.mkdirs()) throw new IOException("Cannot create pack folder");

        String key = pack.uuid.replace("-", "");
        File destination = new File(packs, pack.uuid);
        File staging = new File(packs, ".sr-editor-stage-" + key);
        File backup = new File(packs, ".sr-editor-backup-" + key);
        String listName = behavior ? "world_behavior_packs.json" : "world_resource_packs.json";
        File list = new File(world, listName);
        File indexStage = new File(world, "." + listName + ".sr-editor-stage-" + key);
        File indexBackup = new File(world, "." + listName + ".sr-editor-backup-" + key);

        recoverCategoryInstall(destination, backup, list, indexBackup);
        ServerStore.deleteTree(staging);
        //noinspection ResultOfMethodCallIgnored
        indexStage.delete();
        if (!staging.mkdirs()) throw new IOException("Cannot create pack staging folder");

        boolean packBackupCreated = false;
        boolean packReplacementStarted = false;
        boolean indexBackupCreated = false;
        boolean indexReplacementStarted = false;
        try {
            ServerStore.copyFileOrTree(sourceRoot, staging);

            JSONArray entries;
            try { entries = list.isFile() ? new JSONArray(readText(list)) : new JSONArray(); }
            catch (JSONException e) { throw new IOException("Invalid " + listName, e); }
            for (int i = entries.length() - 1; i >= 0; i--) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry != null && pack.uuid.equalsIgnoreCase(entry.optString("pack_id"))) entries.remove(i);
            }
            JSONObject installed = new JSONObject();
            try {
                installed.put("pack_id", pack.uuid);
                JSONArray version = new JSONArray();
                for (int part : pack.version) version.put(part);
                installed.put("version", version);
                entries.put(installed);
            } catch (JSONException e) { throw new IOException("Cannot create pack index", e); }
            String indexText;
            try { indexText = entries.toString(2); }
            catch (JSONException e) { throw new IOException("Cannot serialize " + listName, e); }
            writeText(indexStage, indexText);

            if (destination.exists()) {
                if (!destination.renameTo(backup)) throw new IOException("Cannot back up the existing pack");
                packBackupCreated = true;
            }
            packReplacementStarted = true;
            if (!staging.renameTo(destination)) ServerStore.copyFileOrTree(staging, destination);
            File installedManifest = new File(destination, "manifest.json");
            if (!installedManifest.isFile() && findManifest(destination, 5) == null) {
                throw new IOException("Installed pack manifest is missing");
            }

            if (list.exists()) {
                if (!list.renameTo(indexBackup)) throw new IOException("Cannot back up the existing world pack index");
                indexBackupCreated = true;
            }
            indexReplacementStarted = true;
            if (!indexStage.renameTo(list)) {
                ServerStore.copyFileOrTree(indexStage, list);
                //noinspection ResultOfMethodCallIgnored
                indexStage.delete();
            }
            if (!list.isFile()) throw new IOException("Cannot activate the world pack index");

            ServerStore.deleteTree(backup);
            ServerStore.deleteTree(indexBackup);
        } catch (IOException e) {
            if (packReplacementStarted) ServerStore.deleteTree(destination);
            if (packBackupCreated && backup.exists() && !backup.renameTo(destination)) {
                throw new IOException("Pack installation failed and the previous pack could not be restored", e);
            }
            if (indexReplacementStarted) ServerStore.deleteTree(list);
            if (indexBackupCreated && indexBackup.exists() && !indexBackup.renameTo(list)) {
                throw new IOException("Pack installation failed and the previous world pack index could not be restored", e);
            }
            throw e;
        } finally {
            ServerStore.deleteTree(staging);
            //noinspection ResultOfMethodCallIgnored
            indexStage.delete();
        }
    }

    private static void recoverCategoryInstall(File destination, File backup, File index, File indexBackup) throws IOException {
        if (backup.exists()) {
            if (destination.exists()) ServerStore.deleteTree(backup);
            else if (!backup.renameTo(destination)) throw new IOException("Cannot recover the previous installed pack");
        }
        if (indexBackup.exists()) {
            if (index.exists()) ServerStore.deleteTree(indexBackup);
            else if (!indexBackup.renameTo(index)) throw new IOException("Cannot recover the previous world pack index");
        }
    }

    private static void extractEmbeddedMcpackArchives(File staging) throws IOException {
        java.util.ArrayDeque<File> queue = new java.util.ArrayDeque<>();
        collectMcpackFiles(staging, queue, 0);
        java.util.Set<String> visited = new java.util.HashSet<>();
        int count = 0;
        while (!queue.isEmpty()) {
            File archive = queue.removeFirst();
            String path = archive.getAbsolutePath();
            if (!visited.add(path)) continue;
            if (++count > 64) throw new IOException("Too many embedded mcpack archives");
            File destination = new File(archive.getParentFile(), ".sr-editor-embedded-" + count);
            if (!destination.mkdirs()) throw new IOException("Cannot create embedded pack folder");
            try {
                ServerStore.extractZip(archive, destination);
                flattenSingleRoot(destination);
                collectMcpackFiles(destination, queue, 0);
            } catch (IOException e) {
                ServerStore.deleteTree(destination);
                throw new IOException("Invalid embedded mcpack archive: " + archive.getName(), e);
            }
        }
    }

    private static void collectMcpackFiles(File folder, java.util.ArrayDeque<File> result, int depth) {
        if (folder == null || depth > 8 || !folder.isDirectory()
                || java.nio.file.Files.isSymbolicLink(folder.toPath())) return;
        File[] children = folder.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (java.nio.file.Files.isSymbolicLink(child.toPath())) continue;
            if (child.isDirectory()) collectMcpackFiles(child, result, depth + 1);
            else if (child.isFile() && child.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".mcpack")) result.add(child);
        }
    }

    private static void flattenSingleRoot(File folder) throws IOException {
        File[] entries = folder.listFiles();
        if (entries == null || entries.length != 1 || !entries[0].isDirectory()) return;
        File inner = entries[0];
        File[] children = inner.listFiles();
        if (children == null) return;
        for (File child : children) {
            File destination = new File(folder, child.getName());
            if (!child.renameTo(destination)) ServerStore.copyFileOrTree(child, destination);
        }
        ServerStore.deleteTree(inner);
    }

    private PackInfo readPack(File root, File manifest) throws IOException, JSONException {
        JSONObject json = new JSONObject(readText(manifest));
        JSONObject header = json.optJSONObject("header");
        if (header == null) throw new IOException("manifest.json has no header");
        String name = header.optString("name", root.getName());
        String uuid = header.optString("uuid", "");
        try { uuid = UUID.fromString(uuid).toString(); }
        catch (Exception e) { throw new IOException("manifest.json has an invalid header UUID", e); }
        JSONArray ver = header.optJSONArray("version");
        int[] version = new int[]{1, 0, 0};
        if (ver != null && ver.length() >= 3) for (int i = 0; i < 3; i++) version[i] = Math.max(0, ver.optInt(i, version[i]));
        boolean behavior = false, resource = false;
        JSONArray modules = json.optJSONArray("modules");
        if (modules != null) for (int i = 0; i < modules.length(); i++) {
            JSONObject module = modules.optJSONObject(i);
            if (module == null) continue;
            String type = module.optString("type", "");
            if ("data".equalsIgnoreCase(type) || "script".equalsIgnoreCase(type)) behavior = true;
            if ("resources".equalsIgnoreCase(type)) resource = true;
        }
        return new PackInfo(root, name, uuid, version, behavior, resource);
    }

    private static File findManifest(File folder, int depth) {
        List<File> manifests = findManifests(folder, depth);
        return manifests.isEmpty() ? null : manifests.get(0);
    }

    private static List<File> findManifests(File folder, int depth) {
        List<File> found = new ArrayList<>();
        collectManifests(folder, depth, found);
        found.sort((a, b) -> a.getAbsolutePath().compareToIgnoreCase(b.getAbsolutePath()));
        return found;
    }

    private static void collectManifests(File folder, int depth, List<File> found) {
        if (folder == null || depth < 0 || !folder.isDirectory()
                || java.nio.file.Files.isSymbolicLink(folder.toPath())) return;
        File direct = new File(folder, "manifest.json");
        if (direct.isFile()) found.add(direct);
        if (depth == 0) return;
        File[] children = folder.listFiles(File::isDirectory);
        if (children == null) return;
        for (File child : children) collectManifests(child, depth - 1, found);
    }

    private static String readText(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            ServerStore.copy(in, out);
            return out.toString("UTF-8");
        }
    }

    private static void writeText(File file, String value) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) { out.write(value.getBytes(StandardCharsets.UTF_8)); }
    }
}
