package org.aquamarine5.brainspark.chaoxingsignfaker.utilities

import java.io.File
import java.security.MessageDigest

/**
 * 计算 UTF-8 字符串的小写十六进制 MD5 摘要。
 * 供验证码令牌等协议签名场景复用（已从原友盟工具类剥离）。
 */
fun md5(input: String): String =
    MessageDigest.getInstance("MD5").digest(input.toByteArray()).toHexString()

/**
 * 流式计算本地文件的小写十六进制 SHA-256 摘要，避免大文件一次性加载到内存。
 */
fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    file.inputStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().toHexString()
}
