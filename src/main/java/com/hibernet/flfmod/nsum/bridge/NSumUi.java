/*
 * NSUM Bridge — HMCL integration for NeoServerUpdateModpack
 * Copyright (C) 2026 HiBerNET
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 2.1 of the License, or
 * (at your option) any later version.
 */
package com.hibernet.flfmod.nsum.bridge;

import com.hibernet.flfmod.api.FLFDialogs;
import com.hibernet.flfmod.uiapi.FLFComponents;
import com.hibernet.flfmod.uiapi.FLFHMCLUIApi;
import com.hibernet.flfmod.uiapi.FLFHMCLUIApi.SettingsArea;
import com.hibernet.flfmod.uiapi.FLFPage;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.Pane;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jackhuang.hmcl.game.HMCLGameInstance;
import org.jackhuang.hmcl.ui.SVG;
import org.jackhuang.hmcl.ui.game.GameSettingsPage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/// NSUM 的 GUI：侧栏分类 + 管理页面 + 设置区。
public final class NSumUi {

    private static final Logger LOG = LogManager.getLogger(NSumUi.class);

    private NSumUi() {
    }

    public static void register() {
        FLFHMCLUIApi api = FLFHMCLUIApi.instance();

        api.registerCategory("nsum", "NSUM");
        api.registerPage("nsum-bridge:home", () -> new FLFPage("NSUM", FLFComponents.column(
                bridgeCard(),
                runtimeCard(),
                reposCard(),
                instancesCard(),
                FLFComponents.card(
                        FLFComponents.label("整合包类型：nsum（导入 *_nsum.zip 即创建受管实例）"),
                        FLFComponents.label("启动方式：nsum-runtime（启动前选择 Git 分支与整合包分支，再同步实例）"),
                        FLFComponents.label("模组共享：Runtime 把 mods 收进 stores/mods 并用硬链接复用（mclhr 兼容）")))));
        api.registerPageButton("nsum", "home", "NSUM 管理", SVG.SETTINGS, "nsum-bridge:home");

        // 对应实例的原生「游戏设置」页：给 NSUM 实例补一个「一直使用」开关。
        api.onPageCreated(GameSettingsPage.class, NSumUi::injectInstanceSettings);

        api.registerSettingsSection(SettingsArea.ABOUT, "NSUM",
                FLFComponents.card(
                        FLFComponents.label("NSUM Runtime 安装在 .hmcl/nsum/runtime，由 NSUM 页面安装。"),
                        FLFComponents.label("启动 NSUM 实例时先同步仓库内容，同步失败默认中止启动。")));
        LOG.info("[NSUM] GUI 注册完成：分类 nsum / 页面 nsum-bridge:home");
    }

    /// 原生「游戏设置」页的 NSUM 卡片。只在实例目录里存在 .NSUM 标记时注入。
    private static void injectInstanceSettings(GameSettingsPage page) {
        try {
            java.lang.reflect.Field field = GameSettingsPage.class.getDeclaredField("gameInstance");
            field.setAccessible(true);
            Object value = field.get(page);
            if (!(value instanceof HMCLGameInstance instance)) {
                return;
            }
            Path root = instance.getRepository().getInstanceRoot(instance.getId());
            NSumInstance.read(root).ifPresent(nsum -> {
                Pane container = FLFComponents.contentContainer(page);
                if (container == null || container.lookup("#nsum-branch-memory") != null) {
                    return;
                }
                Node card = FLFComponents.card(
                        FLFComponents.title("NSUM 启动分支"),
                        FLFComponents.label("启动分支记忆："
                                + (nsum.autoBranch
                                ? "已开启（跳过三步向导）"
                                : "未开启（每次启动询问）")),
                        FLFComponents.label("Git 分支：" + emptyAs(nsum.gitBranch, "（未记录）")
                                + "    整合包分支：" + emptyAs(nsum.branch, "（未记录）")),
                        FLFComponents.button(
                                nsum.autoBranch ? "恢复分支向导" : "一直使用当前分支",
                                () -> toggleAutoBranch(root, nsum)));
                card.setId("nsum-branch-memory");
                container.getChildren().add(0, card);
            });
        } catch (Throwable t) {
            LOG.debug("[NSUM] 实例设置卡片注入跳过: {}", t.toString());
        }
    }

    private static String emptyAs(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static Node bridgeCard() {
        java.util.List<Node> children = new java.util.ArrayList<>();
        children.add(FLFComponents.title("NSUM Bridge"));
        children.add(FLFComponents.label("当前版本：" + NSumBridgeUpdater.currentVersion()));
        children.add(FLFComponents.label("更新地址：metadata.hibernet.top（nsum-bridge）"));
        children.add(FLFComponents.button("检查更新", () -> java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                NSumBridgeUpdater.UpdateInfo info = NSumBridgeUpdater.check();
                javafx.application.Platform.runLater(() -> {
                    if (info == null) {
                        dialog(
                                "当前已是最新版本（" + NSumBridgeUpdater.currentVersion() + "）。",
                                "NSUM Bridge",
                                FLFDialogs.Type.INFO);
                    } else {
                        NSumBridgeUpdater.prompt(info);
                    }
                });
            } catch (Throwable t) {
                javafx.application.Platform.runLater(() -> dialog(
                        "检查更新失败：" + t.getMessage(), "NSUM Bridge",
                        FLFDialogs.Type.ERROR));
            }
        })));
        return FLFComponents.card(children.toArray(Node[]::new));
    }
    private static Node runtimeCard() {
        NSumConfig config = NSumConfig.load();
        NSumRuntime.Status status = NSumRuntime.status();

        List<Node> children = new ArrayList<>();
        children.add(FLFComponents.title("Runtime"));
        children.add(FLFComponents.label(status.installed()
                ? "状态：已安装" + (status.version().isBlank() ? "" : "（" + status.version() + "）")
                : "状态：未安装"));
        children.add(FLFComponents.label("目录：" + NSumPaths.runtimeDir()));
        children.add(FLFComponents.label("分支类型示例：universal（通用）/ client（客户端专用）/ server（服务端专用）"));
        children.add(FLFComponents.label("源目录："
                + (config.getRuntimeSourceDir().isBlank() ? "（未配置）" : config.getRuntimeSourceDir())));

        children.add(FLFComponents.button("安装 / 更新 Runtime", () -> installRuntime(config)));
        children.add(FLFComponents.button("从元数据下载 Runtime", NSumUi::installFromMetadata));
        children.add(FLFComponents.button("从 downloads 安装", NSumAutoInstaller::installFromDownloads));
        children.add(FLFComponents.label("编辑器："
                + (NSumEditor.available() ? "已包含（NeoWorkspaceEditor.exe）" : "未安装（请重新安装 Runtime）")));
        children.add(FLFComponents.button("打开 NSUM 编辑器", () -> {
            if (!NSumEditor.open(NSumPaths.nsumDir().toString())) {
                dialog("无法启动编辑器：Runtime 中缺少 NeoWorkspaceEditor.exe",
                        "NSUM", FLFDialogs.Type.WARNING);
            }
        }));
        return FLFComponents.card(children.toArray(Node[]::new));
    }

    private static Node reposCard() {
        List<Node> children = new ArrayList<>();
        children.add(FLFComponents.title("NSUM 仓库"));
        children.add(FLFComponents.label("新建实例时可选择「克隆 NSUM 仓库」或「创建 NSUM 仓库」，二者都会直接打开编辑器。"));
        children.add(FLFComponents.button("克隆 NSUM 仓库", NSumRepoActions::promptClone));
        children.add(FLFComponents.button("创建 NSUM 仓库", NSumRepoActions::promptCreate));
        return FLFComponents.card(children.toArray(Node[]::new));
    }

    private static void installFromMetadata() {
        CompletableFuture.runAsync(() -> {
            try {
                var project = NSumMetadata.latest(NSumMetadata.TYPE_NSUM);
                if (project == null || project.latest().isBlank()) {
                    Platform.runLater(() -> dialog("无法获取 NSUM 元数据，请检查网络或 metadata.hibernet.top",
                            "NSUM", FLFDialogs.Type.ERROR));
                    return;
                }
                Platform.runLater(() -> NSumAutoInstaller.promptInstall(project, project.latest(),
                        NSumRuntime.status().installed()));
            } catch (Throwable t) {
                LOG.warn("[NSUM] 获取元数据失败: {}", t.toString());
            }
        });
    }

    private static void installRuntime(NSumConfig config) {
        List<Path> candidates = new ArrayList<>();
        if (!config.getRuntimeSourceDir().isBlank()) {
            candidates.add(Path.of(config.getRuntimeSourceDir()));
        }
        candidates.add(NSumPaths.hmclHome().resolve("nsum-runtime"));
        candidates.add(NSumPaths.hmclHome().resolve("deploy"));
        candidates.add(NSumPaths.hmclHome().resolve("NeoServerUpdateModpack"));

        Path source = candidates.stream()
                .filter(Files::isDirectory)
                .filter(p -> Files.isRegularFile(p.resolve(NSumPaths.RUNTIME_EXE)))
                .findFirst()
                .orElse(null);

        if (source == null) {
            dialog(
                    "找不到 NSUM Runtime 源目录。\n\n"
                            + "请把 NSUM 部署目录放到以下任一位置，或在 .hmcl/nsum/config.json "
                            + "的 runtimeSourceDir 里填写绝对路径：\n"
                            + "  - " + NSumPaths.hmclHome().resolve("nsum-runtime") + "\n"
                            + "  - " + NSumPaths.hmclHome().resolve("deploy"),
                    "NSUM", FLFDialogs.Type.WARNING);
            return;
        }

        CompletableFuture.runAsync(() -> {
            try {
                NSumRuntime.Status status = NSumRuntime.install(source, "local");
                Platform.runLater(() -> dialog(
                        "Runtime 已安装：" + status.dir() + "\n版本：" + status.version(),
                        "NSUM", FLFDialogs.Type.SUCCESS));
            } catch (Exception e) {
                LOG.error("[NSUM] 安装 Runtime 失败", e);
                Platform.runLater(() -> dialog(
                        "安装失败：" + e.getMessage(),
                        "NSUM", FLFDialogs.Type.ERROR));
            }
        });
    }

    private static Node instancesCard() {
        List<Path> instances = scanInstances();
        List<Node> children = new ArrayList<>();
        children.add(FLFComponents.title("受管实例（" + instances.size() + "）"));

        if (instances.isEmpty()) {
            children.add(FLFComponents.label("还没有 NSUM 实例。导入 nsum 整合包，或把实例目录加入 NSUM 管理。"));
        } else {
            for (Path root : instances) {
                NSumInstance.read(root).ifPresent(instance -> {
                    children.add(FLFComponents.label(
                            root.getFileName() + "  →  " + instance.repo() + " / " + instance.branch
                                    + (instance.lastSync.isBlank() ? "" : "（上次同步 " + instance.lastSync + "）")));
                    children.add(FLFComponents.label("启动分支记忆："
                            + (instance.autoBranch ? "已开启（跳过三步向导）" : "未开启（每次启动询问）")));
                    children.add(FLFComponents.button(
                            instance.autoBranch ? "恢复分支向导" : "一直使用当前分支",
                            () -> toggleAutoBranch(root, instance)));
                    children.add(FLFComponents.button(
                            "同步 " + root.getFileName() + " 并生成版本描述",
                            () -> syncOne(root, instance)));
                    children.add(FLFComponents.button(
                            "编辑 " + root.getFileName(),
                            () -> {
                                if (!NSumEditor.open(instance.repo)) {
                                    dialog("无法启动编辑器：请先安装包含编辑器的 Runtime",
                                            "NSUM", FLFDialogs.Type.WARNING);
                                }
                            }));
                });
            }
        }

        children.add(FLFComponents.button("同步全部实例", () -> syncAll(instances)));
        return FLFComponents.card(children.toArray(Node[]::new));
    }

    private static void toggleAutoBranch(Path root, NSumInstance instance) {
        if (!instance.autoBranch
                && (instance.gitBranch.isBlank() || instance.branch.isBlank())) {
            dialog("请先完成一次三步分支选择（Git 分支 + 整合包分支），再开启「一直使用」。",
                    "NSUM", FLFDialogs.Type.WARNING);
            return;
        }
        boolean enable = !instance.autoBranch;
        instance.autoBranch = enable;
        try {
            instance.write(root);
            dialog(enable
                            ? "已开启「一直使用」：下次启动将直接使用 Git 分支 "
                                    + instance.gitBranch + " / 整合包分支 " + instance.branch + "。"
                            : "已恢复三步分支向导：下次启动会重新询问 Git 和整合包分支。",
                    "NSUM", FLFDialogs.Type.SUCCESS);
        } catch (Exception e) {
            LOG.warn("[NSUM] 写入分支记忆失败: {}", e.toString());
            dialog("写入实例分支记忆失败：" + e.getMessage(),
                    "NSUM", FLFDialogs.Type.ERROR);
        }
    }

    private static void syncOne(Path root, NSumInstance instance) {
        CompletableFuture.runAsync(() -> {
            NSumRuntime.SyncResult result = NSumRuntime.sync(instance, root);
            Platform.runLater(() -> dialog(
                    result.success()
                            ? "同步完成：" + root.getFileName()
                            : "同步失败：" + result.message(),
                    "NSUM", result.success()
                            ? FLFDialogs.Type.SUCCESS
                            : FLFDialogs.Type.ERROR));
        });
    }

    private static void syncAll(List<Path> instances) {
        CompletableFuture.runAsync(() -> {
            int ok = 0;
            int failed = 0;
            for (Path root : instances) {
                var instance = NSumInstance.read(root);
                if (instance.isEmpty()) {
                    continue;
                }
                NSumRuntime.SyncResult result = NSumRuntime.sync(instance.get(), root);
                if (result.success()) {
                    ok++;
                } else {
                    failed++;
                    LOG.warn("[NSUM] 实例同步失败 {}: {}", root, result.message());
                }
            }
            int successCount = ok;
            int failedCount = failed;
            Platform.runLater(() -> dialog(
                    "同步完成：成功 " + successCount + "，失败 " + failedCount + "（详见 .hmcl/nsum/logs）",
                    "NSUM", FLFDialogs.Type.INFO));
        });
    }

    private static void dialog(String text, String title, FLFDialogs.Type type) {
        FLFDialogs.show(type, title, text);
    }

    private static List<Path> scanInstances() {
        List<Path> result = new ArrayList<>();
        Path versions = NSumPaths.hmclHome().resolve(".minecraft").resolve("versions");
        if (!Files.isDirectory(versions)) {
            return result;
        }
        try (Stream<Path> stream = Files.list(versions)) {
            stream.filter(Files::isDirectory)
                    .filter(p -> Files.isRegularFile(NSumPaths.instanceMarker(p)))
                    .sorted()
                    .forEach(result::add);
        } catch (Exception e) {
            LOG.warn("[NSUM] 扫描实例失败: {}", e.toString());
        }
        return result;
    }
}
