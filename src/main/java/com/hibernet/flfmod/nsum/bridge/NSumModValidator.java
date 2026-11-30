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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

/// 启动前隔离损坏/非 ZIP 的 `mods/*.jar`。
///
/// <p>NeoForge 的早期窗口在扫描 mods 时遇到非 ZIP（例如误命名为 `.jar` 的
/// 指针/文本文件）会直接抛 `zip END header not found`，整个游戏无法启动。
/// NSUM 同步/导入可能带来这类残留文件，因此在启动前把它们移到
/// `<实例>/mods-invalid/`，保留现场并给出明确日志。</p>
final class NSumModValidator {

    private static final Logger LOG = LogManager.getLogger(NSumModValidator.class);

    private NSumModValidator() {
    }

    /// 返回隔离的文件数；每个被隔离的文件通过 `onLine` 报告。
    static int quarantine(Path versionRoot, Consumer<String> onLine) {
        Path mods = versionRoot == null ? null : versionRoot.resolve("mods");
        if (mods == null || !Files.isDirectory(mods)) {
            return 0;
        }
        List<Path> invalid = new ArrayList<>();
        try (var stream = Files.list(mods)) {
            stream.filter(path -> Files.isRegularFile(path)
                            && path.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .forEach(path -> {
                        if (!validJar(path)) {
                            invalid.add(path);
                        }
                    });
        } catch (Exception e) {
            LOG.warn("[NSUM] 扫描 mods 失败: {}", e.toString());
            return 0;
        }
        if (invalid.isEmpty()) {
            return 0;
        }
        Path quarantine = versionRoot.resolve("mods-invalid");
        int moved = 0;
        for (Path source : invalid) {
            try {
                Files.createDirectories(quarantine);
                Path target = quarantine.resolve(source.getFileName().toString());
                if (Files.exists(target)) {
                    target = quarantine.resolve(source.getFileName() + "." + System.nanoTime());
                }
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
                moved++;
                String message = "无效 mod 已隔离：" + source.getFileName() + " -> " + quarantine.getFileName();
                LOG.warn("[NSUM] {}", message);
                if (onLine != null) {
                    onLine.accept(message);
                }
            } catch (Exception e) {
                LOG.warn("[NSUM] 隔离无效 mod 失败 {}: {}", source, e.toString());
            }
        }
        return moved;
    }

    /// 同一内容出现多个文件名时只保留一个（优先无哈希后缀的原始名）。
    ///
    /// <p>mclhr 的 link 历史会在 `mods/` 生成 `<name>_<sha16>_<sha16>.jar` 之类副本；
    /// NeoForge 会把每个路径都加载，模块系统随即报“contains package / exports package”
    /// 冲突。这里按「文件大小 → SHA-256」找出真正重复的文件，其余移到
    /// `<实例>/mods-duplicates/`，不删除内容。</p>
    static int dedupe(Path versionRoot, Consumer<String> onLine) {
        Path mods = versionRoot == null ? null : versionRoot.resolve("mods");
        if (mods == null || !Files.isDirectory(mods)) {
            return 0;
        }
        java.util.Map<Long, List<Path>> bySize = new java.util.HashMap<>();
        try (var stream = Files.list(mods)) {
            stream.filter(path -> Files.isRegularFile(path)
                            && path.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .forEach(path -> {
                        try {
                            bySize.computeIfAbsent(Files.size(path), ignored -> new ArrayList<>()).add(path);
                        } catch (Exception ignored) {
                        }
                    });
        } catch (Exception e) {
            LOG.warn("[NSUM] 扫描重复 mod 失败: {}", e.toString());
            return 0;
        }
        int moved = 0;
        for (List<Path> sameSize : bySize.values()) {
            if (sameSize.size() < 2) {
                continue;
            }
            java.util.Map<String, List<Path>> byHash = new java.util.HashMap<>();
            for (Path path : sameSize) {
                String hash = sha256(path);
                if (hash != null) {
                    byHash.computeIfAbsent(hash, ignored -> new ArrayList<>()).add(path);
                }
            }
            for (List<Path> duplicates : byHash.values()) {
                if (duplicates.size() < 2) {
                    continue;
                }
                duplicates.sort(java.util.Comparator
                        .comparingInt(NSumModValidator::hashSuffixCount)
                        .thenComparing(path -> path.getFileName().toString()));
                Path keep = duplicates.get(0);
                for (int i = 1; i < duplicates.size(); i++) {
                    Path duplicate = duplicates.get(i);
                    try {
                        Path quarantine = versionRoot.resolve("mods-duplicates");
                        Files.createDirectories(quarantine);
                        Path target = quarantine.resolve(duplicate.getFileName().toString());
                        if (Files.exists(target)) {
                            target = quarantine.resolve(duplicate.getFileName() + "." + System.nanoTime());
                        }
                        Files.move(duplicate, target, StandardCopyOption.REPLACE_EXISTING);
                        moved++;
                        String message = "重复 mod 已隔离：" + duplicate.getFileName()
                                + "（与 " + keep.getFileName() + " 内容相同）";
                        LOG.warn("[NSUM] {}", message);
                        if (onLine != null) {
                            onLine.accept(message);
                        }
                    } catch (Exception e) {
                        LOG.warn("[NSUM] 隔离重复 mod 失败 {}: {}", duplicate, e.toString());
                    }
                }
            }
        }
        return moved;
    }

    private static int hashSuffixCount(Path path) {
        String name = path.getFileName().toString();
        if (name.toLowerCase().endsWith(".jar")) {
            name = name.substring(0, name.length() - 4);
        }
        int count = 0;
        while (name.matches(".*_[0-9a-f]{16}")) {
            name = name.substring(0, name.length() - 17);
            count++;
        }
        return count;
    }

    private static String sha256(Path path) {
        try (InputStream input = Files.newInputStream(path)) {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            return null;
        }
    }
    static boolean validJar(Path path) {
        try (InputStream input = Files.newInputStream(path)) {
            byte[] magic = input.readNBytes(4);
            if (magic.length < 4 || magic[0] != 'P' || magic[1] != 'K') {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
        try (ZipFile ignored = new ZipFile(path.toFile())) {
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
