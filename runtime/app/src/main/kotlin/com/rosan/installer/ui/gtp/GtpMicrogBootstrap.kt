// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.ui.gtp

import android.content.Context
import android.content.pm.PackageManager
import com.android.apksig.ApkVerifier
import com.hello.sandbox.SandBoxCore
import com.hello.sandbox.entity.pm.InstallOption
import com.hello.sandbox.entity.pm.PackageInstallRequest
import com.hello.sandbox.fake.frameworks.BUserManager
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONObject

/** Pinned, unmodified upstream APKs; virtual user 0 only, never a physical install. */
internal class GtpMicrogBootstrap(private val context: Context) {
    fun ensureInstalled() {
        check(!context.getSharedPreferences("pref_app", Context.MODE_PRIVATE).getBoolean("has_show_privacy_policy_dlg", true)) { "尚未同意内置服务引导" }
        val pm = checkNotNull(SandBoxCore.getBPackageManager().service) { "虚拟 PM 未连接" }
        val users = checkNotNull(BUserManager.get().service) { "虚拟用户服务未连接" }
        val bundle = context.assets.open("microg/bundle.json").use { JSONObject(String(GtpHostRepository.readBounded(it, 65536), Charsets.UTF_8)) }
        check(bundle.getInt("virtualUser") == 0 && !bundle.getBoolean("physicalInstall")) { "内置服务清单不符合虚拟安装契约" }
        if (!users.exists(0)) check(users.createUser(0)?.id == 0) { "无法创建默认虚拟空间" }
        val temporary = File(context.cacheDir, "gtp-microg-${UUID.randomUUID()}")
        check(temporary.mkdirs()) { "无法创建内置服务暂存目录" }
        val created = ArrayList<String>()
        try {
            val prepared = bundle.getJSONArray("packages").objects().map { metadata ->
                val packageName = metadata.getString("packageName")
                val expected = metadata.getString("sha256")
                val file = File(temporary, "$packageName.apk")
                context.assets.open(metadata.getString("asset")).use { input -> file.outputStream().use { input.copyTo(it) } }
                check(GtpHostRepository.sha256(file) == expected) { "内置服务资产摘要不匹配：$packageName" }
                val info = checkNotNull(context.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)) { "无法解析内置服务：$packageName" }
                check(info.packageName == packageName && info.longVersionCode == metadata.getLong("versionCode") && info.versionName == metadata.getString("versionName")) { "内置服务包名或版本不匹配" }
                val verified = ApkVerifier.Builder(file).build().verify()
                check(verified.isVerified && verified.signerCertificates.isNotEmpty()) { "内置服务 APK 签名验证失败：$packageName" }
                val signers = verified.signerCertificates.map { certificate ->
                    MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it.toInt() and 255) }
                }
                check(signers.all { it == MICROG_CERTIFICATE }) { "内置服务不是固定上游签名：$packageName" }
                val installed = pm.getPackageInstallation(packageName, 0)
                if (installed != null) {
                    check(installed.versionCode.toLong() == metadata.getLong("versionCode") && installed.versionName == metadata.getString("versionName")
                        && installed.signatureSha256.toSet() == signers.toSet() && GtpHostRepository.sha256(File(installed.baseCodePath)) == expected) {
                        "已有 $packageName 与固定内置版本不同；保留已有记录，未覆盖"
                    }
                }
                Triple(packageName, file, installed == null)
            }
            for ((packageName, file, missing) in prepared) {
                if (!missing) continue
                val request = PackageInstallRequest(0, file.absolutePath, InstallOption.installByStorage())
                    .setInstallSource(context.packageName, null, context.packageName).setInstallationOrigin("embedded-microg")
                val result = checkNotNull(pm.installPackage(request)) { "内置服务安装返回空响应" }
                check(result.success) { "内置服务安装失败：$packageName ${result.msg}" }
                created += packageName
                check(pm.getPackageInstallation(packageName, 0) != null) { "内置服务安装记录缺失" }
            }
        } catch (error: Exception) {
            for (packageName in created) {
                try { pm.uninstallPackageAsUser(packageName, 0) } catch (rollback: Exception) { error.addSuppressed(rollback) }
            }
            throw error
        } finally { temporary.deleteRecursively() }
    }
    private companion object {
        const val MICROG_CERTIFICATE = "9bd06727e62796c0130eb6dab39b73157451582cbd138e86c468acc395d14165"
    }
}
