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
