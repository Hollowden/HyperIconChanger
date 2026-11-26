package com.hypericon.changer

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * HyperOS 4 零耗电图标替换引擎
 *
 * 原理：
 * - 不修改、不重编译任何目标 App 的 APK 或签名
 * - 无后台服务、无常驻进程、无 Xposed 持续 Hook（0.000% 额外耗电）
 * - 通过 Root 原子更新 HyperOS 原生主题图标包 /data/system/theme/icons 内的
 *   res/drawable-xxhdpi/<pkg>.png，并保持 system_theme:system_theme 属主、
 *   0755 权限与 theme_data_file SELinux 上下文，桌面与系统界面原生直读。
 */
class ThemeIconEngine(
    private val context: Context,
    private val store: IconStore,
) {
    companion object {
        private const val SYSTEM_THEME_ICONS = "/data/system/theme/icons"
        private const val SYSTEM_THEME_ICONS_TMP = "/data/system/theme/icons.hypericon.tmp"
        private const val DEFAULT_THEME_ICONS = "/system/media/theme/default/icons"
        private const val AI_ICON_DIR = "/data/system/theme/ai_icon"
        private const val CUSTOMIZED_ICON_CACHE = "/data/system/theme_magic/customized_icons"
        private const val SELINUX_CTX = "u:object_r:theme_data_file:s0:c512,c768"

        private const val DEFAULT_TRANSFORM_CONFIG = """<?xml version="1.0" encoding="UTF-8"?>
<IconTransform>
    <PointsMapping>
        <Point fromX="0" fromY="0" toX="-4" toY="-4"/>
        <Point fromX="0" fromY="90" toX="-4" toY="94"/>
        <Point fromX="90" fromY="90" toX="94" toY="94"/>
        <Point fromX="90" fromY="0" toX="94" toY="-4"/>
    </PointsMapping>
    <Config name="ConfigIconMask" value="M0,42.67C0,27.73 0,20.26 2.91,14.56C5.47,9.54 9.54,5.47 14.56,2.91C20.26,0 27.74,0 42.67,0L57.33,0C72.26,0 79.74,0 85.44,2.91C90.46,5.47 94.53,9.54 97.09,14.56C100,20.26 100,27.73 100,42.67L100,57.33C100,72.27 100,79.74 97.09,85.44C94.53,90.46 90.46,94.53 85.44,97.09C79.74,100 72.26,100 57.33,100L42.67,100C27.74,100 20.26,100 14.56,97.09C9.54,94.53 5.47,90.46 2.91,85.44C0,79.74 0,72.27 0,57.33L0,42.67Z" />
</IconTransform>"""
    }

    data class OpResult(val ok: Boolean, val message: String)

    /** 检测 Root 可用性 */
    fun checkRootAvailable(): Boolean {
        val (code, out) = runSu("id")
        return code == 0 && out.contains("uid=0")
    }

    /** 应用单个 App 自定义图标 */
    fun applySingleIcon(
        pkg: String,
        appLabel: String,
        pngBytes: ByteArray,
        restartLauncher: Boolean,
    ): OpResult {
        if (!checkRootAvailable()) {
            return OpResult(false, "未获取到 Root 权限，请在 Magisk / KernelSU / APatch 中授权")
        }
        val workSrc = File(context.cacheDir, "icons_src.zip")
        val workDst = File(context.cacheDir, "icons_dst.zip")
        return try {
            // 1. 拉取当前系统 /data/system/theme/icons 到私有缓存（若不存在则尝试基底默认主题）
            val pullRes = pullCurrentThemeIcons(workSrc)
            if (!pullRes.ok) return pullRes

            // 2. 首次修改该 App 时，精确备份它在原主题里的图标与动态图标（及 ai_icon）
            backupOriginalPackageEntriesIfNeeded(pkg, workSrc)

            // 3. 高速原子重建新 ZIP（替换目标 res/drawable-xxhdpi/<pkg>.png，并移除冲突的动态图标）
            rebuildZipWithOverrides(
                srcZipFile = workSrc,
                dstZipFile = workDst,
                overrides = mapOf(pkg to pngBytes),
                restorePackages = emptySet(),
            )

            // 4. Root 原子写入 + 修复权限/属主/SELinux + 清理该包缓存
            val pushRes = pushAndActivateThemeIcons(workDst, listOf(pkg), restoreAiBackups = emptyList())
            if (!pushRes.ok) return pushRes

            // 5. 写入本地仓储，支持后续还原与换主题后一键重应用
            store.saveCustomIcon(pkg, appLabel, pngBytes)

            // 6. 可选立即重启桌面，让新图标秒级生效
            if (restartLauncher) {
                restartHomeLauncher()
            }
            OpResult(true, if (restartLauncher) "已生效并刷新桌面" else "已写入主题图标包")
        } catch (t: Throwable) {
            OpResult(false, "替换失败：${t.message ?: t.javaClass.simpleName}")
        } finally {
            workSrc.delete()
            workDst.delete()
        }
    }

    /** 还原单个 App 图标 */
    fun restoreSingleIcon(pkg: String, restartLauncher: Boolean): OpResult {
        if (!checkRootAvailable()) {
            return OpResult(false, "未获取到 Root 权限")
        }
        val workSrc = File(context.cacheDir, "icons_src.zip")
        val workDst = File(context.cacheDir, "icons_dst.zip")
        return try {
            val pullRes = pullCurrentThemeIcons(workSrc)
            if (!pullRes.ok) return pullRes

            rebuildZipWithOverrides(
                srcZipFile = workSrc,
                dstZipFile = workDst,
                overrides = emptyMap(),
                restorePackages = setOf(pkg),
            )

            val aiBackup = store.pkgOriginalAiBackup(pkg)
            val restoreAiList = if (aiBackup.exists()) listOf(pkg to aiBackup) else emptyList()
            val pushRes = pushAndActivateThemeIcons(workDst, listOf(pkg), restoreAiBackups = restoreAiList)
            if (!pushRes.ok) return pushRes

            store.removeCustomIcon(pkg)
            if (restartLauncher) {
                restartHomeLauncher()
            }
            OpResult(true, "已还原「$pkg」的默认图标")
        } catch (t: Throwable) {
            OpResult(false, "还原失败：${t.message ?: t.javaClass.simpleName}")
        } finally {
            workSrc.delete()
            workDst.delete()
        }
    }

    /** 一键重新应用所有已保存的自定义图标（切换系统主题后使用） */
    fun reapplyAllCustomIcons(restartLauncher: Boolean): OpResult {
        val all = store.getAllCustomIcons()
        if (all.isEmpty()) return OpResult(false, "当前还没有已保存的自定义图标")
        if (!checkRootAvailable()) return OpResult(false, "未获取到 Root 权限")

        val workSrc = File(context.cacheDir, "icons_src.zip")
        val workDst = File(context.cacheDir, "icons_dst.zip")
        return try {
            val pullRes = pullCurrentThemeIcons(workSrc)
            if (!pullRes.ok) return pullRes

            for (pkg in all.keys) {
                backupOriginalPackageEntriesIfNeeded(pkg, workSrc)
            }
            rebuildZipWithOverrides(
                srcZipFile = workSrc,
                dstZipFile = workDst,
                overrides = all,
                restorePackages = emptySet(),
            )
            val pushRes = pushAndActivateThemeIcons(workDst, all.keys.toList(), restoreAiBackups = emptyList())
            if (!pushRes.ok) return pushRes

            if (restartLauncher) {
                restartHomeLauncher()
            }
            OpResult(true, "已重新应用 ${all.size} 个自定义图标")
        } catch (t: Throwable) {
            OpResult(false, "重应用失败：${t.message ?: t.javaClass.simpleName}")
        } finally {
            workSrc.delete()
            workDst.delete()
        }
    }

    /** 一键还原全部自定义图标 */
    fun restoreAllCustomIcons(restartLauncher: Boolean): OpResult {
        val pkgs = store.getCustomizedPackages()
        if (pkgs.isEmpty()) return OpResult(false, "当前没有需要还原的自定义图标")
        if (!checkRootAvailable()) return OpResult(false, "未获取到 Root 权限")

        val workSrc = File(context.cacheDir, "icons_src.zip")
        val workDst = File(context.cacheDir, "icons_dst.zip")
        return try {
            val pullRes = pullCurrentThemeIcons(workSrc)
            if (!pullRes.ok) return pullRes

            rebuildZipWithOverrides(
                srcZipFile = workSrc,
                dstZipFile = workDst,
                overrides = emptyMap(),
                restorePackages = pkgs,
            )
            val restoreAiList = pkgs.mapNotNull { pkg ->
                val f = store.pkgOriginalAiBackup(pkg)
                if (f.exists()) pkg to f else null
            }
            val pushRes = pushAndActivateThemeIcons(workDst, pkgs.toList(), restoreAiBackups = restoreAiList)
            if (!pushRes.ok) return pushRes

            pkgs.forEach { store.removeCustomIcon(it) }
            if (restartLauncher) {
                restartHomeLauncher()
            }
            OpResult(true, "已还原全部 ${pkgs.size} 个应用图标")
        } catch (t: Throwable) {
            OpResult(false, "全部还原失败：${t.message ?: t.javaClass.simpleName}")
        } finally {
            workSrc.delete()
            workDst.delete()
        }
    }

    /** 单独刷新桌面进程（立即重载图标） */
    fun restartHomeLauncher(): OpResult {
        val (code, out) = runSu(
            """
            rm -rf $CUSTOMIZED_ICON_CACHE/* 2>/dev/null || true
            am force-stop com.miui.home
            """.trimIndent()
        )
        return if (code == 0) OpResult(true, "桌面已刷新") else OpResult(false, "刷新桌面失败：$out")
    }

    /** 将系统当前主题 icons ZIP 复制到缓存目录供高速 Java 处理 */
    private fun pullCurrentThemeIcons(dstFile: File): OpResult {
        dstFile.delete()
        val dstPath = dstFile.absolutePath
        val script = """
            if [ -f "$SYSTEM_THEME_ICONS" ]; then
                cp -f "$SYSTEM_THEME_ICONS" "$dstPath" && chmod 0644 "$dstPath"
            elif [ -f "$DEFAULT_THEME_ICONS" ]; then
                cp -f "$DEFAULT_THEME_ICONS" "$dstPath" && chmod 0644 "$dstPath"
            else
                echo "EMPTY_BASE"
            fi
        """.trimIndent()
        val (code, out) = runSu(script)
        if (code != 0) return OpResult(false, "读取系统主题图标包失败：$out")
        if (out.contains("EMPTY_BASE") || !dstFile.exists() || dstFile.length() == 0L) {
            // 无现成主题包时，自动生成最小合法基底 ZIP
            ZipOutputStream(BufferedOutputStream(FileOutputStream(dstFile))).use { zos ->
                writeDeflatedEntry(zos, "transform_config.xml", DEFAULT_TRANSFORM_CONFIG.toByteArray())
            }
        }
        return OpResult(true, "OK")
    }

    /** 首次修改某包前，备份其在原主题包内的静态图、动态图标以及 ai_icon */
    private fun backupOriginalPackageEntriesIfNeeded(pkg: String, srcZipFile: File) {
        val marker = store.pkgBackupMarker(pkg)
        if (marker.exists()) return
        val dir = store.pkgBackupDir(pkg).apply { mkdirs() }

        val targetPngEntry = "res/drawable-xxhdpi/$pkg.png"
        val fancyPrefix = "fancy_icons/$pkg/"
        val animPrefix = "layer_animating_icons/$pkg/"

        val fancyEntries = mutableListOf<Pair<String, ByteArray>>()
        ZipFile(srcZipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory) continue
                when {
                    e.name == targetPngEntry -> {
                        val bytes = zip.getInputStream(e).use { it.readBytes() }
                        store.pkgOriginalIconBackup(pkg).writeBytes(bytes)
                    }
                    e.name.startsWith(fancyPrefix) || e.name.startsWith(animPrefix) -> {
                        val bytes = zip.getInputStream(e).use { it.readBytes() }
                        fancyEntries.add(e.name to bytes)
                    }
                }
            }
        }
        if (fancyEntries.isNotEmpty()) {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(store.pkgOriginalFancyBackup(pkg)))).use { zos ->
                for ((name, bytes) in fancyEntries) {
                    writeStoredEntry(zos, name, bytes)
                }
            }
        }
        // 同步检查是否原本在 /data/system/theme/ai_icon/<pkg>.png 存在
        val aiBackup = store.pkgOriginalAiBackup(pkg)
        runSu(
            """
            if [ -f "$AI_ICON_DIR/$pkg.png" ]; then
                cp -f "$AI_ICON_DIR/$pkg.png" "${aiBackup.absolutePath}" && chmod 0644 "${aiBackup.absolutePath}"
            fi
            """.trimIndent()
        )
        marker.writeText(System.currentTimeMillis().toString())
        if (!dir.exists()) dir.mkdirs()
    }

    /**
     * 原子流式重建 /data/system/theme/icons ZIP
     * - 未修改的条目原样高效复制
     * - overrides 中的包写入新 PNG（并剔除会抢占静态图的 fancy_icons / layer_animating_icons）
     * - restorePackages 中的包优先恢复备份的原 PNG 与动态图标，原本没有则删除条目
     */
    private fun rebuildZipWithOverrides(
        srcZipFile: File,
        dstZipFile: File,
        overrides: Map<String, ByteArray>,
        restorePackages: Set<String>,
    ) {
        val touchedPkgs = overrides.keys + restorePackages
        val skipPngEntries = touchedPkgs.map { "res/drawable-xxhdpi/$it.png" }.toHashSet()
        val skipPrefixes = touchedPkgs.flatMap {
            listOf("fancy_icons/$it/", "layer_animating_icons/$it/")
        }

        val writtenNames = hashSetOf<String>()
        var hasTransformConfig = false

        ZipFile(srcZipFile).use { zip ->
            ZipOutputStream(BufferedOutputStream(FileOutputStream(dstZipFile), 64 * 1024)).use { zos ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    val name = e.name
                    if (e.isDirectory) continue
                    if (name == "transform_config.xml") hasTransformConfig = true
                    if (name in skipPngEntries) continue
                    if (skipPrefixes.any { name.startsWith(it) }) continue
                    if (!writtenNames.add(name)) continue

                    val bytes = BufferedInputStream(zip.getInputStream(e)).use { it.readBytes() }
                    if (name.endsWith(".png", ignoreCase = true) || name.endsWith(".webp", ignoreCase = true)) {
                        writeStoredEntry(zos, name, bytes)
                    } else {
                        writeDeflatedEntry(zos, name, bytes)
                    }
                }

                // 若基底缺少 transform_config.xml，补齐一份标准 HyperOS 配置
                if (!hasTransformConfig && writtenNames.add("transform_config.xml")) {
                    writeDeflatedEntry(zos, "transform_config.xml", DEFAULT_TRANSFORM_CONFIG.toByteArray())
                }

                // 写入新的自定义图标
                for ((pkg, pngBytes) in overrides) {
                    val entryName = "res/drawable-xxhdpi/$pkg.png"
                    if (writtenNames.add(entryName)) {
                        writeStoredEntry(zos, entryName, pngBytes)
                    }
                }

                // 恢复被还原包的原始主题条目（若原本存在）
                for (pkg in restorePackages) {
                    val origPng = store.pkgOriginalIconBackup(pkg)
                    if (origPng.exists() && origPng.length() > 0) {
                        val entryName = "res/drawable-xxhdpi/$pkg.png"
                        if (writtenNames.add(entryName)) {
                            writeStoredEntry(zos, entryName, origPng.readBytes())
                        }
                    }
                    val origFancy = store.pkgOriginalFancyBackup(pkg)
                    if (origFancy.exists() && origFancy.length() > 0) {
                        ZipFile(origFancy).use { fzip ->
                            val fe = fzip.entries()
                            while (fe.hasMoreElements()) {
                                val item = fe.nextElement()
                                if (!item.isDirectory && writtenNames.add(item.name)) {
                                    val bytes = fzip.getInputStream(item).use { it.readBytes() }
                                    writeStoredEntry(zos, item.name, bytes)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Root 原子落盘并修复权限、属主与 SELinux 上下文 */
    private fun pushAndActivateThemeIcons(
        newZipFile: File,
        affectedPackages: List<String>,
        restoreAiBackups: List<Pair<String, File>>,
    ): OpResult {
        val sb = StringBuilder()
        sb.appendLine("set -e")
        sb.appendLine("mkdir -p /data/system/theme")
        sb.appendLine("cp -f \"${newZipFile.absolutePath}\" \"$SYSTEM_THEME_ICONS_TMP\"")
        sb.appendLine("chown system_theme:system_theme \"$SYSTEM_THEME_ICONS_TMP\"")
        sb.appendLine("chmod 0755 \"$SYSTEM_THEME_ICONS_TMP\"")
        sb.appendLine("chcon $SELINUX_CTX \"$SYSTEM_THEME_ICONS_TMP\" 2>/dev/null || true")
        sb.appendLine("mv -f \"$SYSTEM_THEME_ICONS_TMP\" \"$SYSTEM_THEME_ICONS\"")

        // 清理受影响包的旧图标缓存与 ai_icon（防止旧图抢占）
        for (pkg in affectedPackages) {
            sb.appendLine("rm -f \"$CUSTOMIZED_ICON_CACHE/$pkg\" \"$CUSTOMIZED_ICON_CACHE/$pkg.png\" \"$CUSTOMIZED_ICON_CACHE/${pkg}_\"* 2>/dev/null || true")
            sb.appendLine("rm -f \"$AI_ICON_DIR/$pkg.png\" 2>/dev/null || true")
        }
        // 还原时按需恢复原 ai_icon
        for ((pkg, backupFile) in restoreAiBackups) {
            sb.appendLine("if [ -d \"$AI_ICON_DIR\" ] && [ -f \"${backupFile.absolutePath}\" ]; then")
            sb.appendLine("  cp -f \"${backupFile.absolutePath}\" \"$AI_ICON_DIR/$pkg.png\"")
            sb.appendLine("  chown system_theme:system_theme \"$AI_ICON_DIR/$pkg.png\" 2>/dev/null || true")
            sb.appendLine("  chmod 0777 \"$AI_ICON_DIR/$pkg.png\" 2>/dev/null || true")
            sb.appendLine("  chcon $SELINUX_CTX \"$AI_ICON_DIR/$pkg.png\" 2>/dev/null || true")
            sb.appendLine("fi")
        }

        val (code, out) = runSu(sb.toString())
        return if (code == 0) OpResult(true, "OK") else OpResult(false, "写入系统主题失败：$out")
    }

    private fun writeStoredEntry(zos: ZipOutputStream, name: String, bytes: ByteArray) {
        val crc = CRC32().apply { update(bytes) }.value
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            this.crc = crc
        }
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun writeDeflatedEntry(zos: ZipOutputStream, name: String, bytes: ByteArray) {
        val entry = ZipEntry(name).apply { method = ZipEntry.DEFLATED }
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    /** 通过 su 标准输入安全执行 Root Shell 脚本 */
    private fun runSu(script: String): Pair<Int, String> {
        return try {
            val proc = ProcessBuilder("su").redirectErrorStream(true).start()
            proc.outputStream.bufferedWriter().use { w ->
                w.write(script)
                w.write("\nexit $?\n")
                w.flush()
            }
            val output = proc.inputStream.bufferedReader().readText()
            val exitCode = proc.waitFor()
            exitCode to output.trim()
        } catch (t: Throwable) {
            -1 to (t.message ?: "su 启动失败")
        }
    }
}
