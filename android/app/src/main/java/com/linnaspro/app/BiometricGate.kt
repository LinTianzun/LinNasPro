package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import androidx.annotation.RequiresApi
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.DialogInterface
import android.content.SharedPreferences
import android.hardware.biometrics.BiometricPrompt
import android.hardware.fingerprint.FingerprintManager
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 生物识别门禁 + 敏感串加密存储。
 *
 * - [canUse] 判断设备是否具备可用生物识别(有硬件且已录入)。
 * - [authenticate] 统一封装 API 28+ 的 android.hardware.biometrics.BiometricPrompt、
 *   API 24-27 的 FingerprintManager,以及两者都不可用时的 KeyguardManager 锁屏凭据确认。
 * - [saveSecret]/[loadSecret]/[clearSecret]/[clearAll] 用 Android Keystore 的 AES/GCM
 *   密钥把敏感串加密后存入 SharedPreferences。密钥按用途分开:保险箱密码要求"设备已解锁",
 *   会话 token / 指纹登录账号密码用不约束的密钥(锁屏时后台任务也要能读)。
 *
 * 安全约定:日志不输出敏感内容;密钥失效或解密失败时清理对应密文并视为未启用。
 */
object BiometricGate {

    private const val PREFS = "linnas_secure"
    /** 开关存在普通 prefs("linnas")里:它不是敏感数据,且不能与密文同库(避免误清)。 */
    private const val SWITCH_PREFS = "linnas"
    private const val KEY_ENABLED = "bio_enabled"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    /**
     * 旧密钥别名(2.4.19 及以前):没有任何约束,升级后只用于一次性迁移,迁移成功即删除。
     */
    private const val KEY_ALIAS_LEGACY = "linnas_bio_key"
    /**
     * 2.4.20 引入的"设备必须解锁"别名——当时所有敏感串都用它,导致锁屏时后台任务读不到 token。
     * 现在只作为迁移来源:迁移完成后删除它,否则锁屏时 token 仍然解不开。
     */
    private const val KEY_ALIAS_UNLOCK_V1 = "linnas_secure_key_v2"
    /**
     * 保险箱密码专用密钥:API 28+ 生成时要求"设备已解锁",锁屏状态下的 root / ADB
     * 拿到密文也解不开。保险箱只能在已解锁的界面上操作,不影响任何后台任务。
     */
    private const val ALIAS_VAULT = "linnas_secure_vault_v2"
    /**
     * 其余敏感串(会话 token、指纹登录账号密码)的密钥:刻意**不加**"设备必须解锁"约束,
     * 因为相册备份 / 离线下载等后台任务会在锁屏时被拉起,必须能同步读到 token。
     */
    private const val ALIAS_GENERAL = "linnas_secure_general_v2"
    /** 保险箱密码的键名前缀,与 `VaultSession.passwordKey()` 同源。 */
    private const val VAULT_KEY_PREFIX = "bio_vault_pw|"
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val IV_LENGTH = 12
    /** Keystore 生成/迁移互斥:启动时 Prefs.init 与迁移线程可能同时碰密钥。 */
    private val LOCK = Any()

    /**
     * 单次识别失败(手指没对准等)的提示:系统弹窗不会关闭、用户可直接重试。
     * 调用方用常量区分「可重试的失败」与「弹窗已关闭(取消/锁定)」,
     * 后者才适合回退到密码输入,避免每次按歪都弹一个密码框。
     */
    const val MSG_RETRY = "验证失败,请重试"

    /**
     * 设备是否有可用的生物识别(指纹硬件已录入)。
     *
     * 说明:平台类 android.hardware.biometrics.BiometricManager 并不提供静态 from(Context)
     * (那是 AndroidX biometric 的 API),故这里统一用 FingerprintManager 判断指纹硬件与录入;
     * API 28+ 的实际认证仍走平台 BiometricPrompt(见 authenticatePlatform)。
     */
    fun canUse(ctx: Context): Boolean = fingerprintEnrolled(ctx)

    private fun fingerprintEnrolled(ctx: Context): Boolean = try {
        // minSdk 24:API 23 的版本判断已无意义。
        val fm = ctx.getSystemService(FingerprintManager::class.java) ?: return false
        fm.isHardwareDetected && fm.hasEnrolledFingerprints()
    } catch (_: Exception) {
        false
    }

    /**
     * 生物识别总开关(设置页可开关)。默认 true:老用户升级后行为不变。
     * 只置开关、不删 Keystore 密钥与密文——重新打开即可用,也避免把已保存的
     * 会话/保险箱密码一并清掉(那会让用户在重新打开后还得重输一次)。
     */
    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(SWITCH_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(SWITCH_PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /**
     * 请求生物识别认证。API 28+ 走平台 BiometricPrompt,24-27 走 FingerprintManager,
     * 两者都不可用时降级为 KeyguardManager 的锁屏凭据确认。成功/失败均回调,绝不静默。
     *
     * 总开关关闭时不弹系统验证,直接走 onFail——调用方据此回退到密码/账号路径。
     */
    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFail: (String) -> Unit,
    ) {
        if (!isEnabled(activity)) {
            onFail("已在设置中关闭生物识别")
            return
        }
        if (canUse(activity)) {
            if (Build.VERSION.SDK_INT >= 28) {
                authenticatePlatform(activity, title, subtitle, onSuccess, onFail)
            } else {
                authenticateFingerprint(activity, title, subtitle, onSuccess, onFail)
            }
        } else {
            authenticateCredentialFallback(activity, title, subtitle, onSuccess, onFail)
        }
    }

    /** API 28+:平台 android.hardware.biometrics.BiometricPrompt。 */
    @RequiresApi(android.os.Build.VERSION_CODES.P)
    private fun authenticatePlatform(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFail: (String) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onFail("生物识别不可用:系统版本过低")
            return
        }
        try {
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton(
                    "取消",
                    executor,
                    DialogInterface.OnClickListener { _, _ -> onFail("已取消") },
                )
                .build()
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onFail(errString.toString())
                }

                override fun onAuthenticationFailed() {
                    // 单次识别失败不关弹窗,用 MSG_RETRY 让调用方知道「还能在弹窗里重试」。
                    onFail(MSG_RETRY)
                }
            }
            prompt.authenticate(CancellationSignal(), executor, callback)
        } catch (e: Exception) {
            onFail(ErrorText.reason(activity, e))
        }
    }

    /** API 24-27:android.hardware.fingerprint.FingerprintManager。 */
    private fun authenticateFingerprint(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFail: (String) -> Unit,
    ) {
        try {
            val fm = activity.getSystemService(FingerprintManager::class.java)
                ?: run { onFail("设备不支持指纹"); return }
            val callback = object : FingerprintManager.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: FingerprintManager.AuthenticationResult?) {
                    onSuccess()
                }

                override fun onAuthenticationError(errMsgId: Int, errString: CharSequence) {
                    onFail(errString.toString())
                }

                override fun onAuthenticationHelp(helpMsgId: Int, helpString: CharSequence) {
                    // 系统提示(如"手指移动")不视为失败。
                }

                override fun onAuthenticationFailed() {
                    // 同上:弹窗仍在,提示重试而不是回退到密码。
                    onFail(MSG_RETRY)
                }
            }
            fm.authenticate(null, CancellationSignal(), 0, callback, null)
        } catch (e: Exception) {
            onFail(ErrorText.reason(activity, e))
        }
    }

    /** 降级路径:用 KeyguardManager 的锁屏凭据(PIN/图案/密码)确认。 */
    private fun authenticateCredentialFallback(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFail: (String) -> Unit,
    ) {
        val km = activity.getSystemService(KeyguardManager::class.java)
            ?: run { onFail("设备不支持锁屏凭据"); return }
        if (!km.isDeviceSecure) {
            onFail("该设备未设置锁屏密码,无法使用生物识别登录")
            return
        }
        try {
            val intent = km.createConfirmDeviceCredentialIntent(title, subtitle)
                ?: run { onFail("无法发起锁屏确认"); return }
            val tag = "linnas_cred_${System.identityHashCode(activity)}"
            val registry = activity.activityResultRegistry
            val launcher = registry.register(
                tag,
                ActivityResultContracts.StartActivityForResult(),
            ) { r ->
                if (r.resultCode == Activity.RESULT_OK) onSuccess() else onFail("已取消")
            }
            launcher.launch(intent)
        } catch (e: Exception) {
            onFail(ErrorText.reason(activity, e))
        }
    }

    // ---------- 敏感串加密存储 ----------

    /** 是否存在密文。只读 SharedPreferences,不解密,可以在主线程安全调用。 */
    fun hasSecret(ctx: Context, key: String): Boolean =
        !securePrefs(ctx).getString(key, null).isNullOrBlank()

    /** 该键是否属于"保险箱密码"(需要设备解锁才能解密)。 */
    private fun isVaultKey(key: String): Boolean = key.startsWith(VAULT_KEY_PREFIX)

    /** 该键应该用哪个密钥:保险箱密码用带约束的,其余用不约束的。 */
    private fun targetAlias(key: String): String = if (isVaultKey(key)) ALIAS_VAULT else ALIAS_GENERAL

    /** 加密保存敏感串;失败时清理并返回 false。 */
    fun saveSecret(ctx: Context, key: String, value: String): Boolean {
        val alias = targetAlias(key)
        if (!ensureAlias(alias)) return false
        val blob = encryptWith(alias, value)
        if (blob == null) { clearSecret(ctx, key); return false }
        securePrefs(ctx).edit().putString(key, blob).apply()
        return true
    }

    /**
     * 解密读取;密钥失效或解密失败时清理密文并返回 null。
     * 兼容旧密钥:能用旧别名解开时,顺手用当前该用的密钥重存一份。
     */
    fun loadSecret(ctx: Context, key: String): String? {
        val raw = securePrefs(ctx).getString(key, null) ?: return null
        val target = targetAlias(key)
        decryptWith(target, raw)?.let { return it }
        for (alias in listOf(KEY_ALIAS_UNLOCK_V1, ALIAS_GENERAL, ALIAS_VAULT, KEY_ALIAS_LEGACY)) {
            if (alias == target) continue
            val plain = decryptWith(alias, raw) ?: continue
            if (saveSecret(ctx, key, plain)) return plain
            return plain
        }
        clearSecret(ctx, key)
        return null
    }

    /**
     * 把旧密钥加密的密文迁到各自该用的密钥(保险箱密码→ALIAS_VAULT,其余→ALIAS_GENERAL),
     * 全部成功后再删除旧别名。启动时在后台线程调用一次;失败保持原样,不阻断启动。
     * 锁屏时保险箱密钥不可用,直接跳过等下次(此时明文键也还在,不会丢数据)。
     */
    fun migrate(ctx: Context) {
        synchronized(LOCK) {
            try {
                if (isDeviceLocked(ctx)) return
                val prefs = securePrefs(ctx)
                val entries = prefs.all.entries
                    .filter { it.value is String }
                    .map { it.key to (it.value as String) }
                var allOk = true
                val editor = prefs.edit()
                for ((k, raw) in entries) {
                    val target = targetAlias(k)
                    if (decryptWith(target, raw) != null) continue // 已经是目标密钥
                    var plain: String? = null
                    for (alias in listOf(KEY_ALIAS_UNLOCK_V1, ALIAS_GENERAL, ALIAS_VAULT, KEY_ALIAS_LEGACY)) {
                        if (alias == target) continue
                        plain = decryptWith(alias, raw)
                        if (plain != null) break
                    }
                    if (plain == null) { allOk = false; continue }
                    if (!ensureAlias(target)) { allOk = false; continue }
                    val blob = encryptWith(target, plain)
                    if (blob == null) { allOk = false; continue }
                    editor.putString(k, blob)
                }
                editor.apply()
                if (allOk) dropLegacyAliases()
            } catch (_: Exception) {
                // 迁移是尽力而为:失败时继续用旧密文,功能不受影响。
            }
        }
    }

    private fun dropLegacyAliases() {
        try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(KEY_ALIAS_UNLOCK_V1)) ks.deleteEntry(KEY_ALIAS_UNLOCK_V1)
            if (ks.containsAlias(KEY_ALIAS_LEGACY)) ks.deleteEntry(KEY_ALIAS_LEGACY)
        } catch (_: Exception) {
        }
    }

    private fun isDeviceLocked(ctx: Context): Boolean = try {
        val km = ctx.getSystemService(KeyguardManager::class.java)
        km?.isKeyguardLocked == true
    } catch (_: Exception) {
        false
    }

    fun clearSecret(ctx: Context, key: String) {
        securePrefs(ctx).edit().remove(key).apply()
    }

    fun clearAll(ctx: Context) {
        securePrefs(ctx).edit().clear().apply()
    }

    private fun securePrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 确保目标别名存在(不存在就生成);保险箱别名优先带"设备必须解锁"约束。 */
    private fun ensureAlias(alias: String): Boolean = synchronized(LOCK) {
        try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
            ks.load(null)
            if (ks.containsAlias(alias)) return true
            val wantUnlock = alias == ALIAS_VAULT
            if (generateKey(alias, requireUnlockedDevice = wantUnlock) != null) return true
            if (wantUnlock && generateKey(alias, requireUnlockedDevice = false) != null) return true
            false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 生成密钥;256 位不可用时回退 128 位。
     * requireUnlockedDevice 只在 API 28+ 生效:设备没有安全锁屏时该约束不被支持,
     * 生成会失败,由调用方再试一次不带约束的,保证功能不因加固而中断。
     */
    private fun generateKey(alias: String, requireUnlockedDevice: Boolean): SecretKey? = try {
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(false)
        if (requireUnlockedDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setUnlockedDeviceRequired(true)
        }
        try {
            kg.init(builder.setKeySize(256).build())
        } catch (_: Exception) {
            kg.init(builder.setKeySize(128).build())
        }
        kg.generateKey()
    } catch (_: Exception) {
        null
    }

    /** 用指定别名的密钥加密,返回 base64(iv || ciphertext);失败返回 null。 */
    private fun encryptWith(alias: String, value: String): String? = try {
        val cipher = initCipherWith(alias, Cipher.ENCRYPT_MODE, null) ?: return null
        val iv = cipher.iv
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val blob = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, blob, 0, iv.size)
        System.arraycopy(ct, 0, blob, iv.size, ct.size)
        Base64.encodeToString(blob, Base64.NO_WRAP)
    } catch (_: Exception) {
        null
    }

    /** 用指定别名的密钥解密 base64(iv || ciphertext);失败返回 null。 */
    private fun decryptWith(alias: String, raw: String): String? = try {
        val data = Base64.decode(raw, Base64.NO_WRAP)
        if (data.size <= IV_LENGTH) {
            null
        } else {
            val iv = data.copyOfRange(0, IV_LENGTH)
            val ct = data.copyOfRange(IV_LENGTH, data.size)
            val cipher = initCipherWith(alias, Cipher.DECRYPT_MODE, iv)
            if (cipher == null) null else String(cipher.doFinal(ct), Charsets.UTF_8)
        }
    } catch (_: Exception) {
        null
    }

    private fun initCipherWith(alias: String, mode: Int, iv: ByteArray?): Cipher? = try {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
        ks.load(null)
        val key = ks.getKey(alias, null) as? SecretKey ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (mode == Cipher.ENCRYPT_MODE) {
            cipher.init(mode, key)
        } else {
            cipher.init(mode, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        }
        cipher
    } catch (_: Exception) {
        null
    }
}
