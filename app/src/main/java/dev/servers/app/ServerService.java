package dev.servers.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class ServerService extends Service {
    public static final String ACTION_START = "dev.servers.app.action.START";
    public static final String ACTION_STOP = "dev.servers.app.action.STOP";
    public static final String ACTION_COMMAND = "dev.servers.app.action.COMMAND";
    public static final String EXTRA_SERVER = "server";
    public static final String EXTRA_COMMAND = "command";

    private static final String CHANNEL = "server_runtime";
    private static final int NOTIFICATION_ID = 4107;
    private static final long MAX_LOG_BYTES = 4L * 1024L * 1024L;
    private static final Map<String, Process> PROCESSES = new ConcurrentHashMap<>();
    private static final java.util.Set<String> STARTING = ConcurrentHashMap.newKeySet();
    private static final java.util.Set<String> STOP_REQUESTS = ConcurrentHashMap.newKeySet();
    private static final Map<String, Object> LOG_LOCKS = new ConcurrentHashMap<>();

    private final ExecutorService workers = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "sr-editor-server");
        t.setDaemon(true);
        return t;
    });
    private PowerManager.WakeLock wakeLock;

    @Override public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        String server = intent.getStringExtra(EXTRA_SERVER);
        if (ACTION_START.equals(action)) {
            if (server == null || server.trim().isEmpty()) return START_NOT_STICKY;
            startForeground(NOTIFICATION_ID, buildNotification("Preparing " + server));
            STOP_REQUESTS.remove(server);
            if (isRunning(server) || STARTING.contains(server)) {
                append(server, "[SR-EDITOR] Server is already running or starting");
            } else if (STARTING.add(server)) {
                acquireWakeLock();
                workers.execute(() -> startServer(server));
            }
        } else if (ACTION_STOP.equals(action)) {
            if (server != null) stopServer(server);
            finishIfIdle();
        } else if (ACTION_COMMAND.equals(action)) {
            sendCommand(server, intent.getStringExtra(EXTRA_COMMAND));
        }
        return START_NOT_STICKY;
    }

    private void startServer(String name) {
        Process process = null;
        try {
            File folder = new ServerStore(this).get(name);
            if (folder == null || !folder.isDirectory()) throw new IOException("Server folder not found");
            RuntimeStore runtime = new RuntimeStore(this);
            List<String> missing = runtime.getMissingRequirements();
            if (!missing.isEmpty()) throw new IOException("Linux runtime is incomplete: " + join(missing));

            ServerLauncher.LaunchSpec launch = ServerLauncher.detect(folder);
            if (launch == null) throw new IOException("No start.sh, bedrock_server or .jar launcher was found");

            File nativeDir = new File(getApplicationInfo().nativeLibraryDir);
            File proot = new File(nativeDir, "libproot.so");
            File prootLoader = new File(nativeDir, "libproot-loader.so");
            File prootLoader32 = new File(nativeDir, "libproot-loader32.so");
            if (!proot.isFile() || !prootLoader.isFile()) throw new IOException("Android PRoot host files are missing from the APK");

            String key = serverKey(name);
            File instance = new File(getFilesDir(), "runtime-data/" + key);
            File prootTmp = new File(instance, "proot-tmp");
            File linkStore = new File(instance, "links");
            File serverTmp = new File(instance, "tmp");
            File sharedMemory = new File(instance, "dev-shm");
            File resolv = new File(instance, "resolv.conf");
            ensureDirectory(prootTmp);
            ensureDirectory(linkStore);
            ensureDirectory(serverTmp);
            ensureDirectory(sharedMemory);
            writeResolverConfig(resolv);

            List<String> command = new ArrayList<>();
            command.add(proot.getAbsolutePath());
            command.add("--kill-on-exit");
            command.add("--link2symlink");
            command.add("--sysvipc");
            command.add("-L");
            command.add("-0");
            command.add("-r"); command.add(runtime.rootfs().getAbsolutePath());
            command.add("-b"); command.add("/dev");
            command.add("-b"); command.add("/proc");
            command.add("-b"); command.add("/sys");
            command.add("-b"); command.add("/dev/urandom:/dev/random");
            command.add("-b"); command.add("/proc/self/fd:/dev/fd");
            command.add("-b"); command.add("/proc/self/fd/0:/dev/stdin");
            command.add("-b"); command.add("/proc/self/fd/1:/dev/stdout");
            command.add("-b"); command.add("/proc/self/fd/2:/dev/stderr");
            command.add("-b"); command.add(serverTmp.getAbsolutePath() + ":/tmp");
            command.add("-b"); command.add(sharedMemory.getAbsolutePath() + ":/dev/shm");
            if (resolv.isFile() && resolv.length() > 0) {
                command.add("-b"); command.add(resolv.getAbsolutePath() + ":/etc/resolv.conf");
            }
            command.add("-b"); command.add(folder.getAbsolutePath() + ":/srv/server");
            command.add("-w"); command.add(launch.guestWorkingDirectory);
            command.add("/usr/bin/env");
            command.add("-i");
            command.add("HOME=/root");
            command.add("USER=root");
            command.add("LOGNAME=root");
            command.add("SHELL=/bin/bash");
            command.add("TERM=xterm-256color");
            command.add("LANG=C.UTF-8");
            command.add("TMPDIR=/tmp");
            command.add("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
            command.add("BOX64_LOG=0");
            command.add("BOX64_NOBANNER=1");
            command.add("BOX64_LD_LIBRARY_PATH=/usr/lib/box64-x86_64-linux-gnu:/lib/x86_64-linux-gnu:/usr/lib/x86_64-linux-gnu");
            File javaHome = new File(runtime.rootfs(), "opt/java/temurin-21");
            if (javaHome.isDirectory()) command.add("JAVA_HOME=/opt/java/temurin-21");
            command.add("JAVA17_HOME=/opt/java/temurin-17");
            command.add("JAVA21_HOME=/opt/java/temurin-21");
            command.add("JAVA25_HOME=/opt/java/temurin-25");
            command.add("/bin/bash"); command.add("-lc"); command.add(launch.command);

            ProcessBuilder builder = new ProcessBuilder(command);
            builder.directory(launch.workingDirectory);
            builder.redirectErrorStream(true);
            Map<String, String> env = builder.environment();
            env.clear();
            env.put("PROOT_LOADER", prootLoader.getAbsolutePath());
            env.put("PROOT_TMP_DIR", prootTmp.getAbsolutePath());
            env.put("PROOT_L2S_DIR", linkStore.getAbsolutePath());
            if (prootLoader32.isFile()) env.put("PROOT_LOADER_32", prootLoader32.getAbsolutePath());
            env.put("PATH", "/system/bin");
            env.put("ANDROID_ROOT", "/system");
            env.put("ANDROID_DATA", "/data");

            process = builder.start();
            PROCESSES.put(name, process);
            STARTING.remove(name);
            append(name, "[SR-EDITOR] Launching " + launch.kind);
            updateNotification();
            final Process runningProcess = process;
            if (STOP_REQUESTS.contains(name)) workers.execute(() -> terminateProcess(runningProcess, name));

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(runningProcess.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) append(name, line);
            }
            int exit = runningProcess.waitFor();
            append(name, "[SR-EDITOR] Process exited with code " + exit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            append(name, "[SR-EDITOR] Server runner was interrupted");
        } catch (Exception e) {
            append(name, "[SR-EDITOR] Start failed: " + message(e));
        } finally {
            if (process != null) PROCESSES.remove(name, process);
            STARTING.remove(name);
            STOP_REQUESTS.remove(name);
            updateNotification();
            finishIfIdle();
        }
    }

    private void stopServer(String name) {
        STOP_REQUESTS.add(name);
        Process process = PROCESSES.get(name);
        if (process != null) {
            append(name, "[SR-EDITOR] Stop requested");
            workers.execute(() -> terminateProcess(process, name));
        } else if (STARTING.contains(name)) {
            append(name, "[SR-EDITOR] Stop queued while the server is starting");
        } else {
            append(name, "[SR-EDITOR] Server is not running");
            STOP_REQUESTS.remove(name);
        }
    }

    private void terminateProcess(Process process, String name) {
        if (!process.isAlive()) return;
        try {
            OutputStream stdin = process.getOutputStream();
            stdin.write("stop\n".getBytes(StandardCharsets.UTF_8));
            stdin.flush();
        } catch (Exception ignored) { }
        try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroy();
            if (process.isAlive()) {
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private void sendCommand(String name, String command) {
        if (name == null || command == null || command.trim().isEmpty()) return;
        Process process = PROCESSES.get(name);
        if (process == null || !process.isAlive()) {
            append(name, "[SR-EDITOR] Server is not running; command was not sent");
            return;
        }
        try {
            OutputStream stdin = process.getOutputStream();
            stdin.write((command + "\n").getBytes(StandardCharsets.UTF_8));
            stdin.flush();
        } catch (Exception e) {
            append(name, "[SR-EDITOR] Command failed: " + message(e));
        }
    }

    static boolean isRunning(String name) {
        Process p = PROCESSES.get(name);
        return p != null && p.isAlive();
    }

    static boolean isStarting(String name) { return name != null && STARTING.contains(name); }

    static void requestStart(Context context, String name) {
        Intent intent = new Intent(context, ServerService.class).setAction(ACTION_START).putExtra(EXTRA_SERVER, name);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent); else context.startService(intent);
    }
    static void requestStop(Context context, String name) {
        context.startService(new Intent(context, ServerService.class).setAction(ACTION_STOP).putExtra(EXTRA_SERVER, name));
    }
    static void requestCommand(Context context, String name, String command) {
        context.startService(new Intent(context, ServerService.class).setAction(ACTION_COMMAND).putExtra(EXTRA_SERVER, name).putExtra(EXTRA_COMMAND, command));
    }

    private void writeResolverConfig(File file) {
        try {
            ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network network = manager == null ? null : manager.getActiveNetwork();
            LinkProperties links = network == null || manager == null ? null : manager.getLinkProperties(network);
            if (links == null || links.getDnsServers().isEmpty()) return;
            StringBuilder content = new StringBuilder();
            for (java.net.InetAddress address : links.getDnsServers()) {
                content.append("nameserver ").append(address.getHostAddress()).append('\n');
            }
            content.append("options timeout:2 attempts:2\n");
            File parent = file.getParentFile();
            ensureDirectory(parent);
            try (FileOutputStream out = new FileOutputStream(file, false)) {
                out.write(content.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) { }
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager manager = (PowerManager) getSystemService(POWER_SERVICE);
                if (manager != null) wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SR-EDITOR:Servers");
            }
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
        } catch (Exception ignored) { }
    }

    private void releaseWakeLock() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }
        catch (Exception ignored) { }
    }

    private void finishIfIdle() {
        if (PROCESSES.isEmpty() && STARTING.isEmpty()) {
            releaseWakeLock();
            try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Exception ignored) { }
            stopSelf();
        } else {
            updateNotification();
        }
    }

    private void ensureDirectory(File folder) throws IOException {
        if (folder != null && !folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create " + folder.getName());
    }

    private void append(String name, String line) {
        if (name == null) return;
        File folder = new ServerStore(this).get(name);
        if (folder == null) return;
        Object lock = LOG_LOCKS.computeIfAbsent(name, ignored -> new Object());
        synchronized (lock) {
            File log = new File(folder, "server.log");
            if (log.isFile() && log.length() > MAX_LOG_BYTES) {
                File old = new File(folder, "server.log.1");
                if (old.exists()) ServerStore.deleteTree(old);
                if (!log.renameTo(old)) {
                    try (FileOutputStream out = new FileOutputStream(log, false)) { out.write(new byte[0]); }
                    catch (Exception ignored) { }
                }
            }
            try (FileOutputStream out = new FileOutputStream(log, true)) {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) { }
        }
    }

    private String serverKey(String value) {
        String normalized = value == null ? "unknown" : value;
        return normalized.replaceAll("[^A-Za-z0-9_-]", "_") + "_" + Integer.toHexString(normalized.hashCode());
    }

    private String join(List<String> values) {
        StringBuilder out = new StringBuilder();
        for (String value : values) {
            if (out.length() > 0) out.append(", ");
            out.append(value);
        }
        return out.toString();
    }

    private String message(Throwable error) {
        String value = error.getMessage();
        return value == null || value.trim().isEmpty() ? error.getClass().getSimpleName() : value;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Server processes", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("SR-EDITOR")
                .setContentText(text)
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
    }

    private void updateNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null && !PROCESSES.isEmpty()) {
            manager.notify(NOTIFICATION_ID, buildNotification(PROCESSES.size() + " server(s) running"));
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        for (Process process : PROCESSES.values()) {
            try { process.destroy(); } catch (Exception ignored) { }
        }
        PROCESSES.clear();
        STARTING.clear();
        STOP_REQUESTS.clear();
        releaseWakeLock();
        workers.shutdownNow();
        super.onDestroy();
    }
}
