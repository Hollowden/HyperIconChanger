package com.hypericon.changer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 本地自定义图标与原图标备份仓储
 * - custom_icons/<pkg>.png：用户最终渲染好的 256x256 图标（支持换主题后一键重应用）
 * - pkg_backups/<pkg>/：首次替换该 App 前，从系统主题包中备份的原 PNG 与动态图标压缩包
 */
class IconStore(context: Context) {
    private val rootDir = File(context.filesDir, "hyper_icon_store").apply { mkdirs() }
    private val customDir = File(rootDir, "custom_icons").apply { mkdirs() }
    private val backupDir = File(rootDir, "pkg_backups").apply { mkdirs() }
    private val metaFile = File(rootDir, "customized_meta.json")

    fun customIconFile(pkg: String): File = File(customDir, "$pkg.png")
    fun pkgBackupDir(pkg: String): File = File(backupDir, pkg)
    fun pkgOriginalIconBackup(pkg: String): File = File(pkgBackupDir(pkg), "orig_icon.png")
    fun pkgOriginalFancyBackup(pkg: String): File = File(pkgBackupDir(pkg), "orig_fancy.zip")
    fun pkgOriginalAiBackup(pkg: String): File = File(pkgBackupDir(pkg), "orig_ai.png")
    fun pkgBackupMarker(pkg: String): File = File(pkgBackupDir(pkg), ".backed_up")

    /** 保存用户的自定义图标 PNG 并登记元数据 */
    fun saveCustomIcon(pkg: String, appLabel: String, pngBytes: ByteArray) {
        customIconFile(pkg).writeBytes(pngBytes)
        val map = loadMetaMap().toMutableMap()
        map[pkg] = CustomRecord(
            packageName = pkg,
            appLabel = appLabel,
            updatedAt = System.currentTimeMillis()
        )
        saveMetaMap(map)
    }

    /** 移除自定义记录与渲染缓存 */
    fun removeCustomIcon(pkg: String) {
        customIconFile(pkg).delete()
        pkgBackupDir(pkg).deleteRecursively()
        val map = loadMetaMap().toMutableMap()
        map.remove(pkg)
        saveMetaMap(map)
    }

    /** 读取某个包已保存的自定义图标 Bitmap */
    fun loadCustomBitmap(pkg: String): Bitmap? {
        val f = customIconFile(pkg)
        if (!f.exists()) return null
        return try {
            BitmapFactory.decodeFile(f.absolutePath)
        } catch (_: Throwable) {
            null
        }
    }

    /** 读取所有已自定义包名集合 */
    fun getCustomizedPackages(): Set<String> = loadMetaMap().keys

    /** 读取所有已自定义图标文件（用于换主题后一键重新应用） */
    fun getAllCustomIcons(): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        for (pkg in getCustomizedPackages()) {
            val f = customIconFile(pkg)
            if (f.exists() && f.length() > 0) {
                result[pkg] = f.readBytes()
            }
        }
        return result
    }

    private fun loadMetaMap(): Map<String, CustomRecord> {
        if (!metaFile.exists()) return emptyMap()
        return try {
            val arr = JSONArray(metaFile.readText())
            val out = linkedMapOf<String, CustomRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val pkg = obj.optString("pkg")
                if (pkg.isNotEmpty() && customIconFile(pkg).exists()) {
                    out[pkg] = CustomRecord(
                        packageName = pkg,
                        appLabel = obj.optString("label", pkg),
                        updatedAt = obj.optLong("updatedAt", 0L)
                    )
                }
            }
            out
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun saveMetaMap(map: Map<String, CustomRecord>) {
        val arr = JSONArray()
        for ((_, rec) in map) {
            arr.put(JSONObject().apply {
                put("pkg", rec.packageName)
                put("label", rec.appLabel)
                put("updatedAt", rec.updatedAt)
            })
        }
        metaFile.writeText(arr.toString(2))
    }

    data class CustomRecord(
        val packageName: String,
        val appLabel: String,
        val updatedAt: Long,
    )
}
