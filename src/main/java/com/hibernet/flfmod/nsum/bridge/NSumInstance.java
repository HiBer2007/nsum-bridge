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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/// 实例级 NSUM 标记：<实例目录>/.NSUM/instance.json。
///
/// <p>存在该文件即代表「该实例由 NSUM 管理」：启动时走
/// nsum-runtime 策略，
/// 先让 Runtime 同步仓库内容再交给 HMCL 启动。</p>
public final class NSumInstance {

    private static final Logger LOG = LogManager.getLogger(NSumInstance.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public int schema = 1;
    /// 仓库主地址（旧字段）：`repository.url` 或旧包的 `instance.repo`。
    /// 新包可能同时带多个地址，见 [repoUrls]。
    public String repo = "";
    /// All repository addresses in manifest order (first entry = primary address).
    /// Written manually in [write] so the JSON keeps the `[{type,url}]` shape.
    public transient List<NSumRepoUrl> repoUrls = new ArrayList<>();
    /// Last address that actually worked (remembered so later launches skip dead addresses).
    public String activeRepoUrl = "";
    /// 整合包分支（合并用）。
    public String branch = "base";
    /// 分支类型：universal / client / server（服务端专用包不能用于客户端启动）。
    public String branchType = "universal";
    /// 服务端核心（paper/folia/velocity/…，仅服务端专用包使用）。
    public String core = "";
    /// Git 分支（checkout 用；空 = 与整合包分支同名）。
    public String gitBranch = "";
    /// 用户在分支向导点过「一直使用」：后续启动跳过三步向导，直接使用记住的分支。
    public boolean autoBranch = false;
    /// 整合包文件结构版本（pack_format；旧包为 1）。
    public int packFormat = 1;
    /// 整合包来源提交（导入时记录，便于追溯与缓存）。
    public String sourceCommit = "";
    /// 整合包来源 Git 分支。
    public String sourceGitBranch = "";
    /// 仓库默认分支。
    public String defaultBranch = "";
    /// 展示名。
    public String name = "NSUM";
    /// 游戏版本（如 1.21.4），安装与版本比对用。
    public String gameVersion = "";
    /// 加载器（fabric / quilt / forge / neoforge / …）。
    public String modloader = "";
    /// 加载器版本（如 0.16.10）。
    public String modloaderVersion = "";
    /// 已安装的游戏版本（由安装器写入，用于检测变化后自动切换）。
    public String installedGameVersion = "";
    /// 已安装的加载器类型。
    public String installedModloader = "";
    /// 已安装的加载器版本。
    public String installedLoaderVersion = "";
    /// Runtime 最低版本要求（空 = 不限制）。
    public String minRuntimeVersion = "";
    /// 上次同步时间（ISO-8601，UTC）。
    public String lastSync = "";

    public static Optional<NSumInstance> read(Path versionRoot) {
        Path file = NSumPaths.instanceMarker(versionRoot);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(text).getAsJsonObject();
            NSumInstance instance = new NSumInstance();
            if (obj.has("schema")) instance.schema = obj.get("schema").getAsInt();
            if (obj.has("repo")) instance.repo = obj.get("repo").getAsString();
            if (obj.has("repoUrls")) instance.repoUrls = NSumRepoUrls.parseUrls(obj.get("repoUrls"));
            if (instance.repoUrls.isEmpty()) {
                // Legacy marker: synthesize the address list from the single repo field.
                instance.repoUrls = new ArrayList<>(NSumRepoUrls.single(instance.repo));
            }
            if (obj.has("activeRepoUrl")) instance.activeRepoUrl = obj.get("activeRepoUrl").getAsString();
            if (obj.has("branch")) instance.branch = obj.get("branch").getAsString();
            if (obj.has("branchType")) instance.branchType = obj.get("branchType").getAsString();
            if (obj.has("gitBranch")) instance.gitBranch = obj.get("gitBranch").getAsString();
            if (obj.has("autoBranch")) instance.autoBranch = obj.get("autoBranch").getAsBoolean();
            if (obj.has("packFormat")) instance.packFormat = obj.get("packFormat").getAsInt();
            if (obj.has("sourceCommit")) instance.sourceCommit = obj.get("sourceCommit").getAsString();
            if (obj.has("sourceGitBranch")) instance.sourceGitBranch = obj.get("sourceGitBranch").getAsString();
            if (obj.has("defaultBranch")) instance.defaultBranch = obj.get("defaultBranch").getAsString();
            if (obj.has("name")) instance.name = obj.get("name").getAsString();
            if (obj.has("gameVersion")) instance.gameVersion = obj.get("gameVersion").getAsString();
            if (obj.has("modloader")) instance.modloader = obj.get("modloader").getAsString();
            if (obj.has("modloaderVersion")) instance.modloaderVersion = obj.get("modloaderVersion").getAsString();
            if (obj.has("installedGameVersion")) instance.installedGameVersion = obj.get("installedGameVersion").getAsString();
            if (obj.has("installedModloader")) instance.installedModloader = obj.get("installedModloader").getAsString();
            if (obj.has("installedLoaderVersion")) instance.installedLoaderVersion = obj.get("installedLoaderVersion").getAsString();
            if (obj.has("minRuntimeVersion")) {
                instance.minRuntimeVersion = obj.get("minRuntimeVersion").getAsString();
            }
            if (obj.has("lastSync")) instance.lastSync = obj.get("lastSync").getAsString();
            return Optional.of(instance);
        } catch (Exception e) {
            LOG.warn("[NSUM] 解析实例标记失败 {}: {}", file, e.toString());
            return Optional.empty();
        }
    }

    public void write(Path versionRoot) throws IOException {
        Path file = NSumPaths.instanceMarker(versionRoot);
        Files.createDirectories(file.getParent());
        JsonObject marker = GSON.toJsonTree(this).getAsJsonObject();
        marker.add("repoUrls", NSumRepoUrls.toJson(repoUrls));
        Files.writeString(file, GSON.toJson(marker), StandardCharsets.UTF_8);
    }

    public void touchSyncTime() {
        lastSync = Instant.now().toString();
    }

    /// Primary repository address: the first entry of [repoUrls], falling back to the
    /// legacy [repo] field. Blank when the instance has no address at all.
    public String repo() {
        if (repoUrls != null) {
            for (NSumRepoUrl address : repoUrls) {
                if (address != null && address.present()) {
                    return address.url();
                }
            }
        }
        return repo == null ? "" : repo.trim();
    }

    /// All addresses in fallback order: the remembered working address first (when known),
    /// then the manifest order, then the legacy [repo] field. De-duplicated.
    public List<String> orderedRepoUrls() {
        List<NSumRepoUrl> merged = new ArrayList<>();
        if (repoUrls != null) {
            merged.addAll(repoUrls);
        }
        if (repo != null && !repo.isBlank()) {
            merged.add(NSumRepoUrl.of(repo));
        }
        List<String> urls = new ArrayList<>(NSumRepoUrls.urls(NSumRepoUrls.dedupe(merged)));
        String active = activeRepoUrl == null ? "" : activeRepoUrl.trim();
        if (!active.isEmpty()) {
            urls.removeIf(candidate -> NSumRepoUrls.same(candidate, active));
            urls.add(0, active);
        }
        return urls;
    }

    /// Remembers the address that worked, so the next launch starts there.
    public void setActiveRepo(String url) {
        activeRepoUrl = url == null ? "" : url.trim();
    }

    public boolean hasRepo() {
        return !repo().isBlank();
    }

    public boolean matchesType(String type) {
        return type != null && type.equals(NSumModpackProvider.TYPE);
    }
}
