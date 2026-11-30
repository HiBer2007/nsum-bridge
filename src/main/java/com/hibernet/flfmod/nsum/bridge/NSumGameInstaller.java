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

import com.hibernet.flfmod.api.game.FLFGameInstallSpec;
import com.hibernet.flfmod.api.game.FLFGameRepository;
import com.hibernet.flfmod.api.game.FLFGames;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/// 游戏本体 / 依赖库 / 模组加载器的安装与切换。
///
/// <p>NSum 只声明三元组，真正的 HMCL 安装器调用集中在
/// {@link com.hibernet.flfmod.api.game.FLFGameInstaller} 内。</p>
public final class NSumGameInstaller {

    private static final Logger LOG = LogManager.getLogger(NSumGameInstaller.class);

    private NSumGameInstaller() {
    }

    public static String normalizeLoader(String modloader) {
        return FLFGames.installer().normalizeLoader(modloader);
    }

    /// 三元组是否与实例要求一致（且版本目录存在）。
    public static boolean matches(FLFGameRepository repository, String id, NSumInstance instance) {
        if (repository == null || id == null || instance == null) {
            return false;
        }
        Path versionRoot = repository.instanceRoot(id);
        if (!Files.isRegularFile(versionRoot.resolve(id + ".json"))) {
            return false;
        }
        if (!blank(instance.installedGameVersion)
                && !Objects.equals(instance.installedGameVersion, instance.gameVersion)) {
            return false;
        }
        if (!blank(instance.installedModloader)
                && !Objects.equals(normalizeLoader(instance.installedModloader),
                        normalizeLoader(instance.modloader))) {
            return false;
        }
        return blank(instance.installedLoaderVersion)
                || Objects.equals(instance.installedLoaderVersion, instance.modloaderVersion);
    }

    /// 安装或切换；完成后把三元组写回实例标记。
    public static boolean ensure(FLFGameRepository repository, String id, NSumInstance instance)
            throws Exception {
        if (matches(repository, id, instance)) {
            return false;
        }
        LOG.info("[NSUM] 安装/切换版本: id={}, mc={}, loader={}, loaderVer={}",
                id, instance.gameVersion, instance.modloader, instance.modloaderVersion);
        Path versionRoot = repository.instanceRoot(id);
        Path backup = stashUnregisteredVersion(versionRoot, id);
        if (backup != null) {
            LOG.warn("[NSUM] 版本目录未注册（缺少 {}.json），暂存到 {} 后重装", id, backup);
        }
        try {
            boolean changed = FLFGames.installer().ensure(repository, id,
                    new FLFGameInstallSpec(instance.gameVersion, instance.modloader,
                            instance.modloaderVersion));
            if (backup != null) {
                deleteRecursively(backup);
            }
            if (changed) {
                instance.installedGameVersion = instance.gameVersion;
                instance.installedModloader = instance.modloader;
                instance.installedLoaderVersion = instance.modloaderVersion;
                instance.write(versionRoot);
            }
            return changed;
        } catch (Exception e) {
            if (backup != null) {
                if (Files.exists(versionRoot)) {
                    deleteRecursively(versionRoot);
                }
                try {
                    Files.move(backup, versionRoot);
                } catch (Exception restore) {
                    LOG.error("[NSUM] 恢复版本目录失败: {}", restore.toString());
                }
            }
            throw e;
        }
    }

    /// HMCL 的 openGameBuilderDraft 拒绝“未注册但目录已存在”的版本目录；
    /// 失败导入/手动放置会留下这种目录。挪到备份后返回备份路径，没有则返回 null。
    static Path stashUnregisteredVersion(Path versionRoot, String id) throws Exception {
        if (!Files.isDirectory(versionRoot)
                || Files.isRegularFile(versionRoot.resolve(id + ".json"))) {
            return null;
        }
        Path backup = versionRoot.resolveSibling(id + ".nsum-backup-" + System.nanoTime());
        Files.move(versionRoot, backup);
        return backup;
    }

    private static void deleteRecursively(Path root) {
        try (var stream = Files.walk(root)) {
            stream.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception ignored) {
                }
            });
        } catch (Exception e) {
            LOG.warn("[NSUM] 清理备份目录失败: {}", e.toString());
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
