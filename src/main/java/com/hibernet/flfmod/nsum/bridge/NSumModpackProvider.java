/*
 * NSUM Bridge — HMCL integration for NeoServerUpdateModpack
 * Copyright (C) 2026 HiBERNET
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 2.1 of the License, or
 * (at your option) any later version.
 */
package com.hibernet.flfmod.nsum.bridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.hibernet.flfmod.api.game.FLFGameRepository;
import com.hibernet.flfmod.api.game.FLFGames;
import com.hibernet.flfmod.api.modpack.FLFModpack;
import com.hibernet.flfmod.api.modpack.FLFModpackArchive;
import com.hibernet.flfmod.api.modpack.FLFModpackInstallContext;
import com.hibernet.flfmod.api.modpack.FLFModpackManifest;
import com.hibernet.flfmod.api.modpack.FLFModpackProvider;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jackhuang.hmcl.task.Task;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/// `nsum` 整合包类型：把服务端仓库封装成可导入的整合包。
public final class NSumModpackProvider implements FLFModpackProvider {

    public static final NSumModpackProvider INSTANCE = new NSumModpackProvider();
    public static final String TYPE = "nsum";
    public static final String MANIFEST_NAME = "nsum.index.json";
    public static final String LEGACY_MANIFEST_NAME = "nsum.modpack.json";

    private static final Logger LOG = LogManager.getLogger(NSumModpackProvider.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private NSumModpackProvider() {
    }

    @Override
    public String name() {
        return TYPE;
    }

    @Override
    public FLFModpack readManifest(FLFModpackArchive archive, Path file) throws IOException {
        String json;
        try {
            json = archive.readText(MANIFEST_NAME);
        } catch (IOException e) {
            try {
                json = archive.readText(LEGACY_MANIFEST_NAME);
            } catch (IOException ignored) {
                return null;
            }
        }
        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();

        NSumModpack modpack = new NSumModpack();
        modpack.name = optString(obj, "name", "NSUM");
        modpack.author = optString(obj, "author", "");
        modpack.version = optString(obj, "version", "");
        modpack.gameVersion = optString(obj, "gameVersion", "");
        modpack.description = optString(obj, "description", "");
        modpack.manifest = NSumModpackManifest.INSTANCE;
        modpack.manifestJson = json;

        JsonObject instanceObj = obj.has("instance") && obj.get("instance").isJsonObject()
                ? obj.getAsJsonObject("instance")
                : new JsonObject();
        NSumInstance instance = new NSumInstance();
        instance.name = modpack.name;
        instance.repo = optString(instanceObj, "repo", "");
        instance.branch = optString(instanceObj, "branch", "base");
        instance.gitBranch = optString(instanceObj, "gitBranch", "");
        instance.branchType = optString(instanceObj, "branchType", "universal");
        JsonObject repositoryObj = obj.has("repository") && obj.get("repository").isJsonObject()
                ? obj.getAsJsonObject("repository")
                : new JsonObject();
        // New layout: repository.urls[] (ordered, typed). Legacy packs only carry
        // repository.url, oldest ones only instance.repo - both end up in the same list.
        instance.repoUrls = new ArrayList<>(NSumRepoUrls.fromManifest(repositoryObj, instance.repo));
        if (instance.repo.isBlank() && !instance.repoUrls.isEmpty()) {
            instance.repo = instance.repoUrls.get(0).url();
        }
        instance.defaultBranch = optString(repositoryObj, "default_branch", "");
        instance.sourceCommit = optString(repositoryObj, "commit", "");
        instance.sourceGitBranch = optString(repositoryObj, "git_branch", "");
        modpack.packFormat = obj.has("pack_format") ? obj.get("pack_format").getAsInt() : 1;
        modpack.sourceCommit = instance.sourceCommit;
        modpack.sourceGitBranch = instance.sourceGitBranch;
        instance.core = optString(obj, "core", "");
        instance.gameVersion = modpack.gameVersion;
        instance.modloader = optString(obj, "modloader", "fabric");
        instance.modloaderVersion = optString(obj, "modloaderVersion", "");
        if (obj.has("runtime") && obj.get("runtime").isJsonObject()) {
            instance.minRuntimeVersion = optString(obj.getAsJsonObject("runtime"), "minVersion", "");
        }
        modpack.instance = instance;

        LOG.info("[NSUM] 识别整合包: name={}, version={}, repo={} ({} 个地址), branch={}",
                modpack.name, modpack.version, instance.repo(), instance.repoUrls.size(), instance.branch);
        return modpack;
    }

    @Override
    public Object createCompletionTask(String instanceId, FLFGameRepository repository) {
        return new NSumSyncTask(repository, instanceId);
    }

    @Override
    public Object createUpdateTask(String instanceId, FLFGameRepository repository,
                                   Path archive, FLFModpack modpack, Set<String> excludedFiles) {
        if (modpack instanceof NSumModpack nsum) {
            return nsum.createInstallTask(new FLFModpackInstallContext(repository, instanceId,
                    repository.instanceRoot(instanceId), archive, excludedFiles));
        }
        return null;
    }

    static String optString(JsonObject obj, String key, String fallback) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : fallback;
    }

    /// `nsum` 整合包模型。
    public static final class NSumModpack implements FLFModpack {

        private static final Logger LOG = LogManager.getLogger(NSumModpack.class);

        private String name = "NSUM";
        private String author = "";
        private String version = "";
        private String gameVersion = "";
        private String description = "";
        private FLFModpackManifest manifest = NSumModpackManifest.INSTANCE;
        private NSumInstance instance;
        private String manifestJson = "{}";
        private int packFormat = 1;
        private String sourceCommit = "";
        private String sourceGitBranch = "";

        @Override
        public String name() {
            return name;
        }

        @Override
        public String author() {
            return author;
        }

        @Override
        public String version() {
            return version;
        }

        @Override
        public String gameVersion() {
            return gameVersion;
        }

        @Override
        public String description() {
            return description;
        }

        @Override
        public FLFModpackManifest manifest() {
            return manifest;
        }

        public NSumInstance instance() {
            return instance;
        }

        public String manifestJson() {
            return manifestJson;
        }

        @Override
        public void install(FLFModpackInstallContext context) throws Exception {
            createInstallTask(context).run();
        }

        /// 把导入拆成独立 Task：HMCL 任务窗口会显示每一步的名称、阶段与进度条。
        public Task<Void> createInstallTask(FLFModpackInstallContext context) {
            InstallState state = new InstallState();
            Task<Void> task = new StepTask("NSUM: 解析整合包", "① 读取 nsum.index.json", step -> {
                state.versionRoot = context.instanceRoot();
                state.instance = NSumModpack.this.instance != null
                        ? NSumModpack.this.instance : new NSumInstance();
                if (state.instance.name == null || state.instance.name.isBlank()) {
                    state.instance.name = NSumInstanceVisuals.decorateName(context.instanceId());
                }
                state.instance.packFormat = packFormat;
                state.instance.sourceCommit = sourceCommit;
                state.instance.sourceGitBranch = sourceGitBranch;
                if (!sourceCommit.isBlank() && state.instance.gitBranch.isBlank()) {
                    state.instance.gitBranch = sourceGitBranch;
                }
                step.stage("① 清单： " + state.instance.name + " · 游戏 " + gameVersion
                        + " · 加载器 " + (state.instance.modloader.isBlank() ? "vanilla"
                        : state.instance.modloader + " " + state.instance.modloaderVersion)
                        + " · pack_format " + packFormat);
                step.progress(0.05);
            });

            task = task.thenComposeAsync(() -> new StepTask("NSUM: 安装游戏与加载器",
                    "② 准备 Minecraft 与加载器", step -> {
                step.stage("② 安装 Minecraft " + state.instance.gameVersion + " / "
                        + (state.instance.modloader.isBlank() ? "vanilla" : state.instance.modloader)
                        + " " + state.instance.modloaderVersion
                        + "（HMCL 正在下载游戏、库与加载器，速度取决于网络）");
                step.progress(0.10);
                boolean changed = NSumGameInstaller.ensure(context.repository(),
                        context.instanceId(), state.instance);
                step.stage(changed
                        ? "② 游戏/加载器安装完成"
                        : "② 游戏/加载器已是最新，无需下载");
                step.progress(0.40);
            }));

            task = task.thenComposeAsync(() -> new StepTask("NSUM: 写入实例标记",
                    "③ 写入 .NSUM/instance.json 与图标", step -> {
                step.stage("③ 写入实例标记与图标");
                Files.createDirectories(state.versionRoot);
                state.instance.write(state.versionRoot);
                NSumInstanceVisuals.ensureIcon(state.versionRoot);
                step.progress(0.50);
            }));

            task = task.thenComposeAsync(() -> new StepTask("NSUM: 安装附带文件",
                    "④ 安装 embedded/overrides 文件", step -> {
                step.stage("④ 扫描整合包附带文件…");
                step.progress(0.50);
                state.files = installEmbedded(context.archive(), state.versionRoot,
                        (index, total, relative) -> {
                            step.stage("④ 附带文件 " + index + "/" + total + "：" + relative);
                            step.progress(0.50 + 0.28 * index / Math.max(1, total));
                        });
                step.stage(state.files == 0
                        ? "④ 没有附带文件，跳过"
                        : "④ 附带文件完成，共 " + state.files + " 个");
                step.progress(0.80);
            }));

            task = task.thenComposeAsync(() -> new StepTask("NSUM: 同步整合包内容",
                    "⑤ 调用 Runtime 同步仓库", step -> {
                if (!NSumRuntime.status().installed()) {
                    step.stage("⑤ 跳过内容同步：Runtime 未安装（可在 NSUM 页面安装）");
                    step.progress(0.90);
                    return;
                }
                step.stage("⑤ 同步仓库：" + state.instance.repo());
                step.progress(0.82);
                NSumRuntime.SyncResult result = NSumRuntime.sync(state.instance,
                        state.versionRoot, line -> {
                            String detail = describeRuntimeLine(line);
                            if (!detail.isBlank()) {
                                step.stage("⑤ " + detail);
                            }
                            Integer percent = runtimePercent(line);
                            if (percent != null) {
                                step.progress(0.82 + 0.14 * percent / 100.0);
                            }
                        });
                state.syncMessage = result.message();
                step.stage(result.success()
                        ? "⑤ 仓库内容同步完成"
                        : "⑤ 同步失败，将在启动时重试：" + result.message());
                step.progress(0.94);
                int invalid = NSumModValidator.quarantine(state.versionRoot,
                        line -> step.stage("⑤ " + line));
                int duplicates = NSumModValidator.dedupe(state.versionRoot,
                        line -> step.stage("⑤ " + line));
                if (invalid > 0 || duplicates > 0) {
                    state.cleanup = "无效 " + invalid + " 个 / 重复 " + duplicates + " 个";
                    step.stage("⑤ 已隔离 " + state.cleanup + "（mods-invalid / mods-duplicates）");
                }
                step.progress(0.97);
            }));

            task = task.thenComposeAsync(() -> new StepTask("NSUM: 完成",
                    "⑥ 导入完成", step -> {
                step.stage("⑥ 完成：附带文件 " + state.files + " 个 · "
                        + (state.syncMessage.isBlank() ? "无同步信息" : state.syncMessage));
                step.progress(1.0);
                LOG.info("[NSUM] 实例已创建: {} (pack_format={}, embedded={} 个文件, commit={}, repo={})",
                        state.versionRoot, packFormat, state.files,
                        sourceCommit.isBlank() ? "-" : sourceCommit.substring(0,
                                Math.min(12, sourceCommit.length())), state.instance.repo());
            }));
            return task;
        }

        private static final class InstallState {
            NSumInstance instance;
            Path versionRoot;
            int files;
            String syncMessage = "";
            String cleanup = "";
        }

        @FunctionalInterface
        private interface StepBody {
            void run(StepTask task) throws Exception;
        }

        private static final class StepTask extends Task<Void> {
            private final String initialStage;
            private final StepBody body;

            StepTask(String name, String initialStage, StepBody body) {
                setName(name);
                this.initialStage = initialStage;
                this.body = body;
            }

            @Override
            public void execute() throws Exception {
                setStage(initialStage);
                body.run(this);
            }

            void stage(String text) {
                if (text != null && !text.isBlank()) {
                    setStage(text);
                }
            }

            void progress(double value) {
                updateProgress(Math.max(0.0, Math.min(1.0, value)));
            }
        }

        private static final java.util.regex.Pattern RUNTIME_STEP =
                java.util.regex.Pattern.compile("\\[([A-Za-z_]+)\\s+(\\d+)%\\]\\s*(.*)");
        private static final java.util.regex.Pattern RUNTIME_BAR =
                java.util.regex.Pattern.compile("(\\d+)%\\s*\\|\\s*([^\\[]*)");

        private static Integer runtimePercent(String line) {
            var matcher = RUNTIME_STEP.matcher(line);
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(2));
            }
            matcher = RUNTIME_BAR.matcher(line);
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
            return null;
        }

        private static String describeRuntimeLine(String line) {
            if (line == null) return "";
            var matcher = RUNTIME_STEP.matcher(line);
            if (matcher.find()) {
                String stage = switch (matcher.group(1)) {
                    case "clone" -> "拉取仓库";
                    case "checkout" -> "切换分支";
                    case "merge" -> "合并分支";
                    case "process_files" -> "处理文件";
                    case "pointer" -> "下载指针文件";
                    case "config" -> "同步配置";
                    case "custom_mods" -> "处理自定义模组";
                    case "finalize" -> "生成版本文件";
                    case "server_config" -> "同步服务端配置";
                    case "download" -> "下载";
                    case "done" -> "完成";
                    default -> matcher.group(1);
                };
                String message = matcher.group(3) == null ? "" : matcher.group(3).trim();
                return stage + " " + matcher.group(2) + "%" + (message.isBlank() ? "" : " · " + message);
            }
            matcher = RUNTIME_BAR.matcher(line);
            if (matcher.find()) {
                return matcher.group(1) + "% " + matcher.group(2).trim();
            }
            String trimmed = line.trim();
            if (trimmed.startsWith("[NSUM]")) {
                trimmed = trimmed.substring(6).trim();
            }
            if (trimmed.length() > 90) {
                trimmed = trimmed.substring(0, 87) + "...";
            }
            return trimmed;
        }

        private int installEmbedded(Path zipFile, Path versionRoot,
                                    NSumPackEmbedded.Listener listener) throws IOException {
            int count = NSumPackEmbedded.install(zipFile, versionRoot, manifestJson, listener);
            if (count < 0) {
                return extractOverrides(zipFile, versionRoot);
            }
            return count;
        }

        private int extractOverrides(Path zipFile, Path versionRoot) throws IOException {
            int count = 0;
            try (ZipFile zip = new ZipFile(zipFile.toFile(), StandardCharsets.UTF_8)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String entryName = entry.getName();
                    if (!entryName.startsWith("overrides/") || entry.isDirectory()) {
                        continue;
                    }
                    String relative = entryName.substring("overrides/".length());
                    if (relative.isBlank()) {
                        continue;
                    }
                    Path destination = versionRoot.resolve(relative).normalize();
                    if (!destination.startsWith(versionRoot)) {
                        continue;
                    }
                    Files.createDirectories(destination.getParent());
                    try (InputStream in = zip.getInputStream(entry)) {
                        Files.copy(in, destination, StandardCopyOption.REPLACE_EXISTING);
                    }
                    count++;
                }
            }
            return count;
        }
    }
}
