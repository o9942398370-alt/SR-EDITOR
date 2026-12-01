package dev.servers.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;

public final class MainActivity extends Activity {
    private static final int REQ_SERVER_FOLDER = 1001;
    private static final int REQ_SERVER_ZIP = 1002;
    private static final int REQ_UPDATE_ZIP = 1003;
    private static final int REQ_PACK_ZIP = 1004;
    private static final int REQ_ROOTFS_ZIP = 1005;
    private static final int COLOR_BG = 0xFF080808;
    private static final int COLOR_PANEL = 0xFF151515;
    private static final int COLOR_PANEL_2 = 0xFF202020;
    private static final int COLOR_TEXT = 0xFFF4F4F4;
    private static final int COLOR_MUTED = 0xFF9A9A9A;
    private static final int COLOR_BORDER = 0xFF333333;

    private LinearLayout root;
    private LinearLayout page;
    private LinearLayout nav;
    private ScrollView pageScroll;
    private String tab = "Servers";
    private String pendingUpdateServer;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable terminalRefresh;
    private Runnable serverStatusRefresh;
    private final Map<String, String> displayedServerStates = new LinkedHashMap<>();
    private final Map<String, TextView> terminalOutputs = new LinkedHashMap<>();
    private final Map<String, ScrollView> terminalScrolls = new LinkedHashMap<>();
    private final Map<String, View> terminalCards = new LinkedHashMap<>();

    private ServerStore servers;
    private PackStore packs;
    private RuntimeStore runtime;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(COLOR_BG);
        getWindow().setNavigationBarColor(COLOR_BG);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        servers = new ServerStore(this);
        packs = new PackStore(this);
        runtime = new RuntimeStore(this);
        buildFrame();
        render();
    }

    private void buildFrame() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);
        root.setPadding(dp(16), dp(10), dp(16), dp(8));
        setContentView(root);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayout.HORIZONTAL);
        TextView title = text("SR-EDITOR", 21, COLOR_TEXT, true);
        title.setLetterSpacing(0.04f);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView version = text("5.0.0", 11, COLOR_MUTED, false);
        header.addView(version);
        root.addView(header);

        View line = new View(this);
        line.setBackgroundColor(COLOR_BORDER);
        LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(-1, dp(1));
        lineParams.topMargin = dp(4);
        lineParams.bottomMargin = dp(8);
        root.addView(line, lineParams);

        pageScroll = new ScrollView(this);
        pageScroll.setFillViewport(true);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        pageScroll.addView(page);
        root.addView(pageScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER);
        nav.setPadding(0, dp(8), 0, dp(2));
        root.addView(nav, new LinearLayout.LayoutParams(-1, dp(54)));
    }

    private void render() {
        stopTerminalRefresh();
        stopServerStatusRefresh();
        displayedServerStates.clear();
        page.removeAllViews();
        nav.removeAllViews();
        switch (tab) {
            case "Linux": renderLinux(); break;
            case "Packs": renderPacks(); break;
            case "Settings": renderSettings(); break;
            default: renderServers();
        }
        for (String name : new String[]{"Servers", "Linux", "Packs", "Settings"}) {
            Button item = button(name, name.equals(tab));
            item.setOnClickListener(v -> { tab = name; render(); });
            nav.addView(item, new LinearLayout.LayoutParams(0, dp(42), 1));
        }
        if ("Servers".equals(tab)) startServerStatusRefresh();
    }

    private void renderServers() {
        addSectionTitle("Servers", "Every folder is managed as a separate server.");
        LinearLayout actions = row();
        Button importZip = button("Import ZIP", true);
        importZip.setOnClickListener(v -> chooseFile(REQ_SERVER_ZIP, "application/zip"));
        Button importFolder = button("Import folder", false);
        importFolder.setOnClickListener(v -> chooseFolder(REQ_SERVER_FOLDER));
        actions.addView(importZip, weighted());
        actions.addView(importFolder, weighted());
        page.addView(actions);

        LinearLayout bulkActions = row();
        Button startAll = button("Start all", false);
        startAll.setOnClickListener(v -> {
            if (!runtime.isReady()) {
                toast("Install the Linux runtime before starting servers");
                tab = "Linux";
                render();
                return;
            }
            for (File server : servers.list()) ServerService.requestStart(this, server.getName());
            toast("Starting servers");
            handler.postDelayed(() -> { tab = "Servers"; render(); }, 600);
        });
        Button stopAll = button("Stop all", false);
        stopAll.setOnClickListener(v -> {
            for (File server : servers.list()) ServerService.requestStop(this, server.getName());
            toast("Stop requested for all servers");
        });
        bulkActions.addView(startAll, weighted());
        bulkActions.addView(stopAll, weighted());
        LinearLayout.LayoutParams bulkParams = new LinearLayout.LayoutParams(-1, dp(42));
        bulkParams.topMargin = dp(8);
        page.addView(bulkActions, bulkParams);

        List<File> list = servers.list();
        if (list.isEmpty()) {
            addEmpty("No servers yet", "Copy a Linux server ZIP or folder into SR-EDITOR. A server needs start.sh, bedrock_server or a .jar file.");
            return;
        }
        for (File server : list) addServerCard(server);
        for (File server : list) if (ServerService.isRunning(server.getName())) addTerminalCard(server);
        startTerminalRefresh();
    }

    private void addServerCard(File server) {
        LinearLayout card = card();
        LinearLayout top = row();
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(text(server.getName(), 16, COLOR_TEXT, true));
        boolean running = ServerService.isRunning(server.getName());
        boolean starting = ServerService.isStarting(server.getName());
        displayedServerStates.put(server.getName(), running ? "Running" : starting ? "Starting" : "Stopped");
        TextView status = text(running ? "Running" : starting ? "Starting" : "Stopped", 12,
                running ? 0xFFB8E8C1 : starting ? 0xFFE8D6A0 : COLOR_MUTED, false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-2, -2);
        statusParams.topMargin = dp(3);
        names.addView(status, statusParams);
        top.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        Button update = smallButton("Update");
        update.setOnClickListener(v -> {
            pendingUpdateServer = server.getName();
            if (ServerService.isRunning(server.getName()) || ServerService.isStarting(server.getName())) {
                ServerService.requestStop(this, server.getName());
                waitForServerToStopBeforeUpdate(server.getName(), 0);
            } else {
                chooseFile(REQ_UPDATE_ZIP, "application/zip");
            }
        });
        top.addView(update);
        card.addView(top);

        LinearLayout controls = row();
        Button start = button("Start", true);
        start.setOnClickListener(v -> {
            if (!runtime.isReady()) {
                toast("Install the Linux runtime before starting a server");
                tab = "Linux";
                render();
                return;
            }
            ServerService.requestStart(this, server.getName());
            waitForServerThenOpenTerminal(server.getName(), 0);
        });
        Button terminal = button("Console", false);
        terminal.setOnClickListener(v -> {
            View terminalCard = terminalCards.get(server.getName());
            if (!ServerService.isRunning(server.getName()) || terminalCard == null) {
                toast("The console appears below when this server is running");
                return;
            }
            pageScroll.post(() -> pageScroll.smoothScrollTo(0, terminalCard.getTop()));
        });
        Button stop = button("Stop", false);
        stop.setOnClickListener(v -> {
            ServerService.requestStop(this, server.getName());
            Toast.makeText(this, "Stop requested", Toast.LENGTH_SHORT).show();
        });
        controls.addView(start, weighted());
        controls.addView(terminal, weighted());
        controls.addView(stop, weighted());
        LinearLayout.LayoutParams controlsParams = new LinearLayout.LayoutParams(-1, dp(42));
        controlsParams.topMargin = dp(10);
        card.addView(controls, controlsParams);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.bottomMargin = dp(10);
        page.addView(card, cp);
    }

    private void renderLinux() {
        addSectionTitle("Linux", "The Linux runtime is stored inside the app. Termux is not used by this project.");
        LinearLayout card = card();
        TextView status = text(runtime.isReady() ? "Runtime ready" : "Runtime incomplete", 16, COLOR_TEXT, true);
        card.addView(status);
        List<String> missing = runtime.getMissingRequirements();
        String detailText = missing.isEmpty()
                ? "ARM64 Linux, Box64 and the Android PRoot host files were found."
                : "Missing: " + android.text.TextUtils.join(" • ", missing);
        TextView details = text(detailText, 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-1, -2);
        dp.topMargin = dp(7);
        card.addView(details, dp);
        Button install = button("Install Linux ZIP", true);
        install.setOnClickListener(v -> chooseFile(REQ_ROOTFS_ZIP, "application/zip"));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(44));
        bp.topMargin = dp(12);
        card.addView(install, bp);
        page.addView(card);

        addEmpty("Runtime status", runtime.isReady()
                ? "The runtime files were found. Start a server from the Servers page."
                : "Build the ARM64 Linux runtime ZIP with this project's Linux runtime workflow, then install it here. The APK must also include the Android PRoot host binaries.");
    }

    private void renderPacks() {
        addSectionTitle("Packs", "Import .mcpack, .mcaddon or ZIP packs, then install them into a Bedrock server.");
        Button add = button("Import pack", true);
        add.setOnClickListener(v -> chooseFile(REQ_PACK_ZIP, "application/zip"));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, dp(44));
        ap.bottomMargin = dp(12);
        page.addView(add, ap);
        List<PackStore.PackInfo> list = packs.list();
        if (list.isEmpty()) {
            addEmpty("No packs found", "A pack archive must contain a valid manifest.json.");
            return;
        }
        for (PackStore.PackInfo pack : list) {
            LinearLayout card = card();
            card.addView(text(pack.name, 15, COLOR_TEXT, true));
            String type = pack.behavior && pack.resource ? "Behavior + Resource" : pack.behavior ? "Behavior" : pack.resource ? "Resource" : "Unknown module type";
            TextView meta = text(type + "  •  " + pack.version[0] + "." + pack.version[1] + "." + pack.version[2], 11, COLOR_MUTED, false);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
            mp.topMargin = dp(4);
            card.addView(meta, mp);
            Button install = button("Install into server", false);
            install.setOnClickListener(v -> choosePackServer(pack));
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, dp(40));
            ip.topMargin = dp(10);
            card.addView(install, ip);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
            cp.bottomMargin = dp(10);
            page.addView(card, cp);
        }
    }

    private void renderSettings() {
        addSectionTitle("Settings", "App-managed runtime and server storage.");
        LinearLayout card = card();
        addInfoRow(card, "Servers", servers.root().getAbsolutePath());
        addInfoRow(card, "Linux rootfs", runtime.rootfs().getAbsolutePath());
        addInfoRow(card, "App package", getPackageName());
        addInfoRow(card, "Android API", String.valueOf(Build.VERSION.SDK_INT));
        page.addView(card);
        Button refresh = button("Refresh", false);
        refresh.setOnClickListener(v -> render());
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, dp(42));
        rp.topMargin = dp(12);
        page.addView(refresh, rp);
    }

    private void addInfoRow(LinearLayout parent, String title, String value) {
        TextView a = text(title, 12, COLOR_MUTED, false);
        TextView b = text(value, 12, COLOR_TEXT, false);
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(-1, -2);
        p1.topMargin = dp(7);
        parent.addView(a, p1);
        parent.addView(b);
    }

    private void choosePackServer(PackStore.PackInfo pack) {
        List<File> list = servers.list();
        if (list.isEmpty()) { toast("No servers found"); return; }
        String[] names = new String[list.size()];
        for (int i = 0; i < list.size(); i++) names[i] = list.get(i).getName();
        new AlertDialog.Builder(this).setTitle("Install into which server?").setItems(names, (dialog, which) -> {
            File selected = list.get(which);
            if (ServerService.isRunning(selected.getName()) || ServerService.isStarting(selected.getName())) {
                toast("Stop the server before installing packs");
                return;
            }
            try {
                packs.install(pack, selected);
                toast("Pack installed. Restart the server to load it.");
            } catch (Exception e) { toast("Install failed: " + e.getMessage()); }
        }).setNegativeButton("Cancel", null).show();
    }

    private void waitForServerToStopBeforeUpdate(String name, int attempt) {
        if (!ServerService.isRunning(name) && !ServerService.isStarting(name)) {
            chooseFile(REQ_UPDATE_ZIP, "application/zip");
            return;
        }
        if (attempt >= 48) {
            pendingUpdateServer = null;
            toast("The server did not stop in time. Update cancelled.");
            return;
        }
        handler.postDelayed(() -> waitForServerToStopBeforeUpdate(name, attempt + 1), 250);
    }

    private void waitForServerThenOpenTerminal(String name, int attempt) {
        if (ServerService.isRunning(name)) {
            tab = "Servers";
            render();
            return;
        }
        if (!ServerService.isStarting(name)) {
            toast("Server could not start. Check its server.log file.");
            render();
            return;
        }
        if (attempt >= 480) {
            toast("Server startup is taking too long. Check its server.log file.");
            render();
            return;
        }
        handler.postDelayed(() -> waitForServerThenOpenTerminal(name, attempt + 1), 250);
    }

    private void addTerminalCard(File server) {
        String name = server.getName();
        LinearLayout terminal = card();
        LinearLayout header = row();
        TextView label = text("Console  •  " + name, 13, COLOR_TEXT, true);
        header.addView(label, new LinearLayout.LayoutParams(0, dp(28), 1));
        TextView state = text("RUNNING", 10, 0xFFB8E8C1, true);
        header.addView(state);
        terminal.addView(header);

        TextView output = text(readLog(name), 11, 0xFFE4E4E4, false);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        ScrollView logScroll = new ScrollView(this);
        logScroll.setFillViewport(false);
        logScroll.addView(output);
        LinearLayout.LayoutParams logParams = new LinearLayout.LayoutParams(-1, dp(150));
        logParams.topMargin = dp(5);
        terminal.addView(logScroll, logParams);
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        terminalOutputs.put(name, output);
        terminalScrolls.put(name, logScroll);

        LinearLayout inputRow = row();
        EditText command = new EditText(this);
        command.setSingleLine(true);
        command.setTextColor(COLOR_TEXT);
        command.setHintTextColor(COLOR_MUTED);
        command.setHint("Command");
        command.setTextSize(12);
        command.setInputType(InputType.TYPE_CLASS_TEXT);
        command.setBackground(background(COLOR_PANEL_2, COLOR_BORDER, 10));
        command.setPadding(dp(10), 0, dp(10), 0);
        inputRow.addView(command, new LinearLayout.LayoutParams(0, dp(40), 1));
        Button send = smallButton("Send");
        send.setOnClickListener(v -> {
            String value = command.getText().toString().trim();
            if (!value.isEmpty()) {
                ServerService.requestCommand(this, name, value);
                command.setText("");
            }
        });
        inputRow.addView(send);
        Button stop = smallButton("Stop");
        stop.setOnClickListener(v -> ServerService.requestStop(this, name));
        inputRow.addView(stop);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, dp(42));
        inputParams.topMargin = dp(7);
        terminal.addView(inputRow, inputParams);

        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.topMargin = dp(10);
        page.addView(terminal, cardParams);
        terminalCards.put(name, terminal);
    }

    private void startServerStatusRefresh() {
        serverStatusRefresh = new Runnable() {
            @Override public void run() {
                if (!"Servers".equals(tab) || isFinishing() || isDestroyed()) return;
                List<File> current = servers.list();
                boolean changed = current.size() != displayedServerStates.size();
                if (!changed) {
                    for (File server : current) {
                        String name = server.getName();
                        String state = ServerService.isRunning(name) ? "Running"
                                : ServerService.isStarting(name) ? "Starting" : "Stopped";
                        if (!state.equals(displayedServerStates.get(name))) {
                            changed = true;
                            break;
                        }
                    }
                }
                if (changed) {
                    render();
                    return;
                }
                handler.postDelayed(this, 1000);
            }
        };
        handler.postDelayed(serverStatusRefresh, 1000);
    }

    private void stopServerStatusRefresh() {
        if (serverStatusRefresh != null) handler.removeCallbacks(serverStatusRefresh);
        serverStatusRefresh = null;
    }

    private void startTerminalRefresh() {
        if (terminalOutputs.isEmpty()) return;
        terminalRefresh = new Runnable() {
            @Override public void run() {
                boolean stopped = false;
                for (Map.Entry<String, TextView> entry : terminalOutputs.entrySet()) {
                    String name = entry.getKey();
                    if (!ServerService.isRunning(name)) stopped = true;
                    TextView output = entry.getValue();
                    ScrollView scroll = terminalScrolls.get(name);
                    boolean followOutput = scroll == null || !scroll.canScrollVertically(1);
                    output.setText(readLog(name));
                    if (scroll != null && followOutput) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                }
                if (stopped) {
                    render();
                    return;
                }
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(terminalRefresh);
    }

    private void stopTerminalRefresh() {
        if (terminalRefresh != null) handler.removeCallbacks(terminalRefresh);
        terminalRefresh = null;
        terminalOutputs.clear();
        terminalScrolls.clear();
        terminalCards.clear();
    }

    private String readLog(String name) {
        File folder = servers.get(name);
        if (folder == null) return "No log";
        File log = new File(folder, "server.log");
        if (!log.isFile()) return "No log yet. Start the server first.";
        try (FileInputStream in = new FileInputStream(log)) {
            long length = log.length();
            long skip = Math.max(0, length - 16000);
            long skipped = 0;
            while (skipped < skip) {
                long count = in.skip(skip - skipped);
                if (count > 0) {
                    skipped += count;
                } else if (in.read() == -1) {
                    break;
                } else {
                    skipped++;
                }
            }
            byte[] data = new byte[(int) Math.min(16000, Math.max(0, length - skipped))];
            int count = 0;
            while (count < data.length) {
                int read = in.read(data, count, data.length - count);
                if (read < 0) break;
                count += read;
            }
            return count <= 0 ? "" : new String(data, 0, count, StandardCharsets.UTF_8);
        } catch (Exception e) { return "Cannot read log: " + e.getMessage(); }
    }

    private void chooseFolder(int request) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, request);
    }

    private void chooseFile(int request, String mime) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{mime, "application/zip", "application/octet-stream",
                "application/x-zip-compressed", "application/x-mcaddon", "application/x-mcpack"});
        startActivityForResult(intent, request);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (requestCode == REQ_SERVER_FOLDER) {
                int resultFlags = data.getFlags();
                if ((resultFlags & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }
                if ((resultFlags & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                }
                DocumentFile document = DocumentFile.fromTreeUri(this, uri);
                String name = document == null ? "Server" : document.getName();
                importServerFolderAsync(uri, name);
                return;
            } else if (requestCode == REQ_SERVER_ZIP) {
                importServerZipAsync(uri);
                return;
            } else if (requestCode == REQ_UPDATE_ZIP) {
                String updateTarget = pendingUpdateServer;
                pendingUpdateServer = null;
                if (updateTarget == null) throw new IllegalStateException("No server selected");
                updateServerAsync(updateTarget, uri);
                return;
            } else if (requestCode == REQ_PACK_ZIP) {
                importPackAsync(uri);
                return;
            } else if (requestCode == REQ_ROOTFS_ZIP) {
                installRuntimeAsync(uri);
                return;
            }
            render();
        } catch (Exception e) {
            toast("Operation failed: " + e.getMessage());
        }
    }


    private void importServerZipAsync(Uri uri) {
        runImportTask("Importing server", "Extracting and checking server files...", () -> {
            File imported = servers.importZip(uri, displayName(uri));
            return imported.getName();
        }, name -> {
            tab = "Servers";
            toast("Imported " + name);
            render();
        });
    }

    private void importServerFolderAsync(Uri uri, String folderName) {
        runImportTask("Importing server folder", "Copying and checking server files...", () -> {
            File imported = servers.importFolder(uri, folderName);
            return imported.getName();
        }, name -> {
            tab = "Servers";
            toast("Imported " + name);
            render();
        });
    }

    private void importPackAsync(Uri uri) {
        runImportTask("Importing pack", "Extracting and validating pack manifests...", () -> {
            List<PackStore.PackInfo> imported = packs.importArchive(uri, displayName(uri));
            if (imported.size() == 1) return "Imported " + imported.get(0).name;
            return "Imported " + imported.size() + " packs";
        }, message -> {
            tab = "Packs";
            toast(message);
            render();
        });
    }

    private interface ImportWork { String run() throws Exception; }
    private interface ImportSuccess { void accept(String result); }

    private void runImportTask(String title, String message, ImportWork work, ImportSuccess success) {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle(title);
        progress.setMessage(message);
        progress.setIndeterminate(true);
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            String result = null;
            String error = null;
            try { result = work.run(); }
            catch (Exception e) { error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }
            final String completed = result;
            final String failure = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                if (failure != null) {
                    toast("Import failed: " + failure);
                } else {
                    success.accept(completed);
                }
            });
        }, "sr-editor-import").start();
    }

    private void updateServerAsync(String serverName, Uri uri) {
        if (ServerService.isRunning(serverName) || ServerService.isStarting(serverName)) {
            toast("Stop the server before updating it");
            return;
        }
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle("Updating server");
        progress.setMessage("Extracting and validating server files...");
        progress.setIndeterminate(true);
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            String error = null;
            try { servers.updateFromZip(serverName, uri, displayName(uri)); }
            catch (Exception e) { error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }
            final String result = error;
            runOnUiThread(() -> {
                progress.dismiss();
                tab = "Servers";
                if (result == null) toast("Updated " + serverName + ". Restart the server to load it.");
                else toast("Update failed: " + result);
                render();
            });
        }, "sr-editor-server-update").start();
    }

    private void installRuntimeAsync(Uri uri) {
        for (File server : servers.list()) {
            if (ServerService.isRunning(server.getName()) || ServerService.isStarting(server.getName())) {
                toast("Stop all servers before replacing the Linux runtime");
                return;
            }
        }
        ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle("Installing Linux runtime");
        progress.setMessage("Extracting and validating the ARM64 runtime...");
        progress.setIndeterminate(true);
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            String error = null;
            try { runtime.installRootfsZip(uri); }
            catch (Exception e) { error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }
            final String result = error;
            runOnUiThread(() -> {
                progress.dismiss();
                tab = "Linux";
                if (result == null && runtime.isReady()) toast("Linux runtime installed");
                else toast("Runtime installation failed: " + (result == null ? "runtime validation failed" : result));
                render();
            });
        }, "sr-editor-runtime-install").start();
    }

    private String displayName(Uri uri) {
        DocumentFile file = DocumentFile.fromSingleUri(this, uri);
        return file == null ? "Archive.zip" : file.getName();
    }

    private void addSectionTitle(String title, String subtitle) {
        TextView h = text(title, 20, COLOR_TEXT, true);
        page.addView(h);
        TextView s = text(subtitle, 12, COLOR_MUTED, false);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(5);
        p.bottomMargin = dp(14);
        page.addView(s, p);
    }

    private void addEmpty(String title, String message) {
        LinearLayout box = card();
        box.setGravity(Gravity.CENTER);
        box.addView(text(title, 15, COLOR_TEXT, true));
        TextView m = text(message, 12, COLOR_MUTED, false);
        m.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(8);
        box.addView(m, p);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = dp(6);
        page.addView(box, cp);
    }

    private LinearLayout card() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(13), dp(12), dp(13), dp(12));
        layout.setBackground(background(COLOR_PANEL, COLOR_BORDER, 13));
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private Button button(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(12);
        button.setTextColor(primary ? 0xFF080808 : COLOR_TEXT);
        button.setAllCaps(false);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setGravity(Gravity.CENTER);
        GradientDrawable shape = background(primary ? 0xFFF1F1F1 : COLOR_PANEL_2, COLOR_BORDER, 10);
        if (Build.VERSION.SDK_INT >= 21) {
            int rippleColor = primary ? 0x26000000 : 0x2AFFFFFF;
            GradientDrawable mask = background(0xFFFFFFFF, 0xFFFFFFFF, 10);
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), shape, mask));
        } else {
            button.setBackground(shape);
        }
        return button;
    }

    private Button smallButton(String label) {
        Button button = button(label, false);
        button.setTextSize(11);
        button.setPadding(dp(6), 0, dp(6), 0);
        return button;
    }

    private GradientDrawable background(int fill, int stroke, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private LinearLayout.LayoutParams weighted() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(42), 1);
        p.leftMargin = dp(3);
        p.rightMargin = dp(3);
        return p;
    }

    @Override protected void onDestroy() {
        stopTerminalRefresh();
        stopServerStatusRefresh();
        super.onDestroy();
    }

    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
}
