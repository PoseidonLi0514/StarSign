package org.aquamarine5.brainspark.chaoxingsignfaker.utilities

import java.security.MessageDigest

/**
 * 计算 UTF-8 字符串的小写十六进制 MD5 摘要。
 * 供验证码令牌等协议签名场景复用（已从原友盟工具类剥离）。
 */
fun md5(input: String): String =
    MessageDigest.getInstance("MD5").digest(input.toByteArray()).toHexString()
