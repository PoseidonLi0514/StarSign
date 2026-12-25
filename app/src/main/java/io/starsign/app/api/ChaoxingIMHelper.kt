/*
 * Copyright (c) 2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.api

import android.content.Context
import android.util.Base64
import com.alibaba.fastjson2.JSON
import com.alibaba.fastjson2.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import io.starsign.app.datastore.ChaoxingIMGroupClass
import io.starsign.app.datastore.easemob.MessageBody
import io.starsign.app.datastore.easemob.Meta
import io.starsign.app.entity.ChaoxingCourseEntity
import io.starsign.app.entity.ChaoxingEasemobIMConfig
import io.starsign.app.entity.ChaoxingEasemobIMGroup
import io.starsign.app.entity.ChaoxingGroupSignActivityEntity
import io.starsign.app.entity.ChaoxingIMConfig
import io.starsign.app.entity.ChaoxingIMGroup
import io.starsign.app.logging.DiagnosticLevel
import io.starsign.app.logging.DiagnosticLogger
import io.starsign.app.utilities.ChaoxingParseDataException
import io.starsign.app.utilities.chaoxingDataStore
import io.starsign.app.utilities.checkResponseThrowException
import io.starsign.app.utilities.requirePredictable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

object ChaoxingIMHelper {
    private class ChaoxingIMConfigParseException(
        arg: String,
        message: String? = null,
        data: String? = null,
        throwable: Throwable? = null
    ) : ChaoxingParseDataException(
        "IM配置解析异常: $arg 获取失败，${message ?: "未知错误"}",
        throwable,
        data = data
    )

    @Deprecated(
        message = "The service of im.chaoxing.com is no longer available. Please use the new interface based on easecdn.com. For more information, please refer to: https://github.com/aquamarine5/ChaoxingSignFaker/issues/188",
        replaceWith = ReplaceWith("URL_EASEMOB_IM_TOKEN")
    )
    val URL_IM_ME = "https://im.chaoxing.com/webim/me".toHttpUrl()

    @Deprecated(message = "The service of im.chaoxing.com is no longer available. Please use the new interface based on easecdn.com. For more information, please refer to: https://github.com/aquamarine5/ChaoxingSignFaker/issues/188")
    val URL_IM_GROUPS = "https://im.chaoxing.com/webim/message/list/getMessageList".toHttpUrl()

    val URL_EASEMOB_IM_TOKEN = "https://a1-vip6.easemob.com/cx-dev/cxstudy/token".toHttpUrl()
    const val URL_EASEMOB_IM_JOINED_GROUPS =
        "https://a1-vip6.easemob.com/cx-dev/cxstudy/users/%s/joined_chatgroups?detail=true&version=v3&pagenum=1&pagesize=200"
    const val URL_EASEMOB_IM_GROUP_DETAIL =
        "https://a1-vip6.easemob.com/cx-dev/cxstudy/chatgroups/%s?version=v3"

    const val URL_MESSAGE_ROAMING =
        "https://a1-vip6.easecdn.com/cx-dev/cxstudy/users/%s/messageroaming"
    const val USER_AGENT_EASEMOB = "Easemob-SDK(Android) 4.9.0.1"
    const val GROUP_TYPE_CUSTOM_CLASS = 104
    private const val DEFAULT_CUSTOM_CLASS_IMAGE_URL =
        "https://p.ananas.chaoxing.com/star3/270_160c/669ca80d6a0c5f74835bb936a41aabca.jpg"
    private const val CUSTOM_CLASS_LABEL = "自定义班级"

    val IM_GROUP_CLASS_CACHE_INTERVAL = TimeUnit.DAYS.toMillis(1)
    private val IM_GROUP_FALLBACK_REFRESH_COOLDOWN_MS = TimeUnit.SECONDS.toMillis(60)
    private const val HTTP_CODE_UNAUTHORIZED = 401

    internal data class EasemobIMGroupDetailResult(
        val group: ChaoxingEasemobIMGroup,
        val isMember: Boolean
    )

    private data class AccountIMGroupCache(
        val groups: List<ChaoxingEasemobIMGroup>,
        val updatedAtMs: Long
    )

    // 按手机号隔离内存群聊缓存，兼顾主账号快速命中与克隆模式隔离（不污染主账号 DataStore）
    private val accountIMGroupsCache = ConcurrentHashMap<String, AccountIMGroupCache>()

    val IM_ENCRYPTED_KEY = "SL2(M/eD".toByteArray(Charsets.UTF_8)

    fun desDecrypt(imEncryptedPassword: String): String {
        @Suppress("GetInstance")
        val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
        val secretKey = SecretKeySpec(IM_ENCRYPTED_KEY, "DES")
        cipher.init(Cipher.DECRYPT_MODE, secretKey)
        return cipher.doFinal(imEncryptedPassword.hexToByteArray()).toString(Charsets.UTF_8)
    }

    suspend fun getEasemobConfig(httpClient: ChaoxingHttpClient): ChaoxingEasemobIMConfig {
        return withContext(Dispatchers.IO) {
            httpClient.newCall(
                Request.Builder().url(URL_EASEMOB_IM_TOKEN)
                    .post(
                        JSONObject()
                            .fluentPut("grant_type", "password")
                            .fluentPut(
                                "password",
                                desDecrypt(httpClient.userEntity.imEncryptedPassword)
                            )
                            .fluentPut("username", httpClient.userEntity.uid)
                            .toJSONString().toRequestBody()
                    )
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("User-Agent", USER_AGENT_EASEMOB)
                    .build()
            ).execute().use {
                it.checkResponseThrowException()
                val jsonObject = JSONObject.parseObject(it.body.string())
                return@use ChaoxingEasemobIMConfig(
                    jsonObject.getString("access_token"),
                    jsonObject.getJSONObject("user").getString("uuid"),
                    jsonObject.getJSONObject("user").getString("username")
                )
            }
        }
    }

    internal fun extractCourseIdFromCourseInfo(courseInfo: JSONObject?): Long? {
        if (courseInfo == null) return null
        // 抓包实测环信群元数据中课程 ID 键名普遍带尾部空格（"courseid "），同时兼容标准键名
        val keys = arrayOf("courseid ", "courseid", "courseId")
        for (key in keys) {
            val raw = runCatching { courseInfo.getLong(key) }.getOrNull()
                ?: courseInfo.getString(key)?.trim()?.toLongOrNull()
            if (raw != null && raw > 0L) return raw
        }
        return null
    }

    internal fun extractClassIdFromCourseInfo(courseInfo: JSONObject?): Int? {
        if (courseInfo == null) return null
        val keys = arrayOf("classid", "classId", "clazzid", "clazzId")
        for (key in keys) {
            val raw = runCatching { courseInfo.getInteger(key) }.getOrNull()
                ?: courseInfo.getString(key)?.trim()?.toIntOrNull()
            if (raw != null && raw > 0) return raw
        }
        return null
    }

    internal fun parseEasemobIMGroup(groupJson: JSONObject): ChaoxingEasemobIMGroup? {
        val groupId = groupJson.getString("id")?.takeUnless { it.isBlank() } ?: return null
        val rawDescription = groupJson.getString("description")
        val jsonDescription = rawDescription?.takeUnless { it.isBlank() }?.let { desc ->
            runCatching { JSONObject.parseObject(desc) }.getOrNull()
        }
        val courseInfo = jsonDescription?.getJSONObject("courseInfo")
        val chatName = groupJson.getString("name")?.takeUnless { it.isBlank() }
            ?: courseInfo?.getString("coursename")?.takeUnless { it.isBlank() }
            ?: return null
        return ChaoxingEasemobIMGroup(
            chatName = chatName,
            id = groupId,
            imageUrl = courseInfo?.getString("imageUrl"),
            groupType = jsonDescription?.getInteger("groupType"),
            classId = extractClassIdFromCourseInfo(courseInfo),
            courseId = extractCourseIdFromCourseInfo(courseInfo)
        )
    }

    internal fun parseEasemobIMGroupDetailResult(
        responseBody: String
    ): EasemobIMGroupDetailResult? {
        val root = runCatching { JSONObject.parseObject(responseBody) }.getOrNull() ?: return null
        val dataArray = runCatching { root.getJSONArray("data") }.getOrNull()
        val groupObject = dataArray?.firstOrNull() as? JSONObject
            ?: runCatching { root.getJSONObject("data") }.getOrNull()
            ?: root
        val group = parseEasemobIMGroup(groupObject) ?: return null
        // 环信对公开群非成员也会返回详情，但 permission 为 "none"，此类结果不应写入当前账号的群缓存
        val isMember = !groupObject.getString("permission").equals("none", ignoreCase = true)
        return EasemobIMGroupDetailResult(group = group, isMember = isMember)
    }

    internal fun parseEasemobIMGroupDetailResponse(responseBody: String): ChaoxingEasemobIMGroup? =
        parseEasemobIMGroupDetailResult(responseBody)?.group

    /**
     * 从环信群聊列表中提取自定义班级（groupType=104）并合成为课程列表实体，排除已存在于常规课程列表的班级。
     */
    internal fun buildCustomClassCourses(
        imGroups: List<ChaoxingEasemobIMGroup>,
        existingClassIds: Set<Int>,
        isCloneSession: Boolean
    ): List<ChaoxingCourseEntity> = imGroups
        .asSequence()
        .filter { group ->
            group.groupType == GROUP_TYPE_CUSTOM_CLASS &&
                (group.classId ?: 0) > 0 &&
                (group.courseId ?: 0L) > 0L &&
                group.classId !in existingClassIds
        }
        .distinctBy { it.classId }
        .map { group ->
            ChaoxingCourseEntity(
                courseName = group.chatName,
                teacherName = null,
                courseId = group.courseId!!,
                classId = group.classId!!,
                className = group.chatName,
                imageUrl = group.imageUrl?.takeUnless { it.isBlank() }
                    ?: DEFAULT_CUSTOM_CLASS_IMAGE_URL,
                schools = CUSTOM_CLASS_LABEL,
                isCloneSession = isCloneSession
            )
        }
        .toList()

    internal fun buildIMGroupClassMappings(
        courses: List<ChaoxingCourseEntity>,
        imGroups: List<ChaoxingEasemobIMGroup>
    ): List<ChaoxingIMGroupClass> {
        val groupsByChatName = imGroups.groupBy { it.chatName }
        val groupsByClassId = imGroups.filter { it.classId != null }.groupBy { it.classId!! }
        val coveredClassIds = mutableSetOf<Int>()

        val courseMappings = courses.groupBy { it.courseName }.mapNotNull { (courseName, matchedCourses) ->
            val classIds = matchedCourses.map { it.classId }.distinct()
            val matchedByClassId = classIds.flatMap { groupsByClassId[it].orEmpty() }
            val matchedGroups = (matchedByClassId + groupsByChatName[courseName].orEmpty())
                .distinctBy { it.id }
            val chatIds = matchedGroups.mapNotNull { it.id.toLongOrNull() }.distinct()
            if (chatIds.isEmpty()) return@mapNotNull null
            coveredClassIds.addAll(classIds)
            ChaoxingIMGroupClass.newBuilder()
                .addAllClassId(classIds.map { it.toLong() })
                .setCourseId(matchedCourses.first().courseId)
                .addAllChatId(chatIds)
                .setChatName(courseName)
                .build()
        }

        // 保留未出现在常规课程列表中的自定义班级（groupType=104 等），按 (classId, courseId) 隔离避免同名群覆盖
        val customClassMappings = imGroups
            .filter { group ->
                val classId = group.classId
                val courseId = group.courseId
                classId != null && classId > 0 && courseId != null && courseId > 0L &&
                    classId !in coveredClassIds
            }
            .groupBy { it.classId!! to it.courseId!! }
            .mapNotNull { (key, grouped) ->
                val (classId, courseId) = key
                val chatIds = grouped.mapNotNull { it.id.toLongOrNull() }.distinct()
                if (chatIds.isEmpty()) return@mapNotNull null
                ChaoxingIMGroupClass.newBuilder()
                    .addClassId(classId.toLong())
                    .setCourseId(courseId)
                    .addAllChatId(chatIds)
                    .setChatName(grouped.first().chatName)
                    .build()
            }

        return courseMappings + customClassMappings
    }

    internal fun findCourseIdInIMGroups(
        groups: List<ChaoxingEasemobIMGroup>,
        classId: Int,
        chatId: Long?
    ): Long? {
        if (classId > 0) {
            groups.firstOrNull { it.classId == classId && (it.courseId ?: 0L) > 0L }
                ?.courseId
                ?.let { return it }
        }
        val chatIdStr = chatId?.takeIf { it > 0L }?.toString() ?: return null
        return groups.firstOrNull { group ->
            group.id == chatIdStr &&
                (group.courseId ?: 0L) > 0L &&
                (classId <= 0 || group.classId == null || group.classId == classId)
        }?.courseId
    }

    internal fun findCourseIdInStoredMappings(
        mappings: List<ChaoxingIMGroupClass>,
        classId: Int,
        chatId: Long?
    ): Long? {
        if (classId > 0) {
            val targetClassId = classId.toLong()
            val matched = mappings.filter {
                it.courseId > 0L && it.classIdList.contains(targetClassId)
            }
            // 优先匹配单班级精确记录（如自定义班级），再退回合并记录
            (matched.firstOrNull { it.classIdCount == 1 } ?: matched.firstOrNull())
                ?.courseId
                ?.let { return it }
        }
        if (chatId != null && chatId > 0L) {
            return mappings.firstOrNull { mapping ->
                mapping.courseId > 0L &&
                    mapping.chatIdList.contains(chatId) &&
                    (classId <= 0 || mapping.classIdCount == 0 ||
                        mapping.classIdList.contains(classId.toLong()))
            }?.courseId
        }
        return null
    }

    private fun mergeGroupIntoAccountCache(
        phoneNumber: String,
        group: ChaoxingEasemobIMGroup
    ) {
        accountIMGroupsCache.compute(phoneNumber) { _, existing ->
            val updatedList = buildList {
                existing?.groups?.forEach { cached ->
                    if (cached.id != group.id) add(cached)
                }
                add(group)
            }
            // 单群插入不重置全量列表更新时间，避免阻止后续全量刷新
            AccountIMGroupCache(updatedList, existing?.updatedAtMs ?: 0L)
        }
    }

    private suspend fun upsertGroupMappingInDataStore(
        context: Context,
        expectedPhoneNumber: String,
        group: ChaoxingEasemobIMGroup
    ) {
        val classId = group.classId?.takeIf { it > 0 } ?: return
        val courseId = group.courseId?.takeIf { it > 0L } ?: return
        val chatId = group.id.toLongOrNull()?.takeIf { it > 0L } ?: return
        val newMapping = ChaoxingIMGroupClass.newBuilder()
            .addClassId(classId.toLong())
            .setCourseId(courseId)
            .addChatId(chatId)
            .setChatName(group.chatName)
            .build()
        runCatching {
            context.chaoxingDataStore.updateData { dataStore ->
                if (dataStore.loginSession.phoneNumber != expectedPhoneNumber) {
                    return@updateData dataStore
                }
                val retained = dataStore.imGroupClassIdsList.filterNot { existing ->
                    existing.classIdCount == 1 &&
                        existing.classIdList.firstOrNull() == classId.toLong()
                }
                dataStore.toBuilder()
                    .clearImGroupClassIds()
                    .addAllImGroupClassIds(retained)
                    .addImGroupClassIds(newMapping)
                    .build()
            }
        }.onFailure {
            if (it is CancellationException) throw it
        }
    }

    suspend fun getEasemobIMGroups(
        httpClient: ChaoxingHttpClient,
        imConfig: ChaoxingEasemobIMConfig
    ): List<ChaoxingEasemobIMGroup> {
        return withContext(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            httpClient.newCall(
                Request.Builder()
                    .url(URL_EASEMOB_IM_JOINED_GROUPS.format(imConfig.username))
                    .addHeader("Authorization", "Bearer ${imConfig.accessToken}")
                    .header("User-Agent", USER_AGENT_EASEMOB)
                    .build()
            ).execute().use { response ->
                response.checkResponseThrowException()
                val jsonArray = JSONObject.parseObject(response.body.string()).getJSONArray("data")
                val groups = buildList {
                    if (jsonArray != null) {
                        for (index in jsonArray.indices) {
                            runCatching {
                                parseEasemobIMGroup(jsonArray.getJSONObject(index))
                            }.getOrNull()?.let { add(it) }
                        }
                    }
                }
                accountIMGroupsCache[httpClient.phoneNumber] =
                    AccountIMGroupCache(groups, System.currentTimeMillis())
                DiagnosticLogger.logFetch(
                    subCategory = "fetch.im_groups",
                    message = "拉取环信群聊列表成功，共 ${groups.size} 个群聊",
                    fields = mapOf(
                        "groupCount" to groups.size,
                        "customClassCount" to groups.count { it.groupType == GROUP_TYPE_CUSTOM_CLASS },
                        "rawCount" to (jsonArray?.size ?: 0),
                        "costMs" to (System.currentTimeMillis() - startMs)
                    )
                )
                return@withContext groups
            }
        }
    }

    /**
     * 拉取当前账号（含克隆账号）的自定义班级（groupType=104）供课程列表合并展示。
     * 环信异常时降级回内存缓存或空列表，不阻断常规课程列表加载。
     */
    suspend fun fetchCustomClassCourses(
        httpClient: ChaoxingHttpClient,
        existingClassIds: Set<Int>,
        isCloneSession: Boolean
    ): List<ChaoxingCourseEntity> = withContext(Dispatchers.IO) {
        val groups = runCatching {
            getEasemobIMGroups(httpClient, httpClient.getIMConfig())
        }.onFailure {
            if (it is CancellationException) throw it
        }.getOrElse {
            runCatching {
                getEasemobIMGroups(httpClient, httpClient.getIMConfig(isForceRefresh = true))
            }.onFailure { retryError ->
                if (retryError is CancellationException) throw retryError
                DiagnosticLogger.logFetch(
                    subCategory = "fetch.custom_classes",
                    message = "拉取自定义班级失败，降级使用缓存: ${retryError.message}",
                    level = DiagnosticLevel.WARN,
                    fields = mapOf("isCloneSession" to isCloneSession)
                )
            }.getOrNull() ?: accountIMGroupsCache[httpClient.phoneNumber]?.groups.orEmpty()
        }
        buildCustomClassCourses(groups, existingClassIds, isCloneSession)
    }

    /**
     * 按群聊 chatId 查询环信单群详情，用于本地缓存未命中时快速反查自定义班级的 courseId。
     */
    private suspend fun fetchEasemobIMGroupDetailResult(
        httpClient: ChaoxingHttpClient,
        chatId: String
    ): EasemobIMGroupDetailResult? = withContext(Dispatchers.IO) {
        if (chatId.isBlank()) return@withContext null
        fun executeRequest(accessToken: String) = httpClient.newCall(
            Request.Builder()
                .url(URL_EASEMOB_IM_GROUP_DETAIL.format(chatId))
                .addHeader("Authorization", "Bearer $accessToken")
                .header("User-Agent", USER_AGENT_EASEMOB)
                .build()
        ).execute()

        val initialToken = httpClient.getIMConfig().accessToken
        val detailResult = executeRequest(initialToken).use { response ->
            if (response.code == HTTP_CODE_UNAUTHORIZED) {
                null to true
            } else if (!response.isSuccessful) {
                null to false
            } else {
                parseEasemobIMGroupDetailResult(response.body.string()) to false
            }
        }.let { (parsed, isTokenExpired) ->
            if (!isTokenExpired) {
                parsed
            } else {
                val refreshedToken = httpClient.getIMConfig(isForceRefresh = true).accessToken
                executeRequest(refreshedToken).use { retryResponse ->
                    if (!retryResponse.isSuccessful) null
                    else parseEasemobIMGroupDetailResult(retryResponse.body.string())
                }
            }
        }
        // 仅当调用账号确为群成员时才并入其内存群缓存，避免非成员扫码查公开群污染本地缓存
        if (detailResult != null && detailResult.isMember) {
            mergeGroupIntoAccountCache(httpClient.phoneNumber, detailResult.group)
        }
        detailResult
    }

    suspend fun getEasemobIMGroupDetail(
        httpClient: ChaoxingHttpClient,
        chatId: String
    ): ChaoxingEasemobIMGroup? = fetchEasemobIMGroupDetailResult(httpClient, chatId)?.group

    /**
     * 在常规课程列表未命中时，按「内存缓存 -> 主账号 DataStore -> 单群详情 -> 全量群聊刷新」顺序反查 courseId。
     * 主账号与克隆账号按手机号隔离，克隆账号不会污染主账号的 DataStore 缓存。
     */
    suspend fun resolveCourseIdFromIM(
        httpClient: ChaoxingHttpClient,
        context: Context?,
        classId: Int,
        chatId: Long?,
        isCloneSession: Boolean
    ): Long? = withContext(Dispatchers.IO) {
        if (classId <= 0 && (chatId == null || chatId <= 0L)) return@withContext null
        val cached = accountIMGroupsCache[httpClient.phoneNumber]
        cached?.let {
            findCourseIdInIMGroups(it.groups, classId, chatId)?.let { resolved ->
                return@withContext resolved
            }
        }

        if (!isCloneSession && context != null) {
            val storedResolved = runCatching {
                val dataStore = context.chaoxingDataStore.data.first()
                if (dataStore.loginSession.phoneNumber != httpClient.phoneNumber) return@runCatching null
                findCourseIdInStoredMappings(dataStore.imGroupClassIdsList, classId, chatId)
            }.onFailure {
                if (it is CancellationException) throw it
            }.getOrNull()
            if (storedResolved != null) return@withContext storedResolved
        }

        if (chatId != null && chatId > 0L) {
            val detailResult = runCatching {
                fetchEasemobIMGroupDetailResult(httpClient, chatId.toString())
            }.onFailure {
                if (it is CancellationException) throw it
                DiagnosticLogger.logFetch(
                    subCategory = "fetch.im_course_resolve",
                    message = "按 chatId 查环信单群详情失败: ${it.message}",
                    level = DiagnosticLevel.WARN,
                    fields = mapOf(
                        "classId" to classId,
                        "chatId" to chatId,
                        "isCloneSession" to isCloneSession
                    )
                )
            }.getOrNull()
            val detailGroup = detailResult?.group
            val detailCourseId = detailGroup?.takeIf {
                classId <= 0 || it.classId == null || it.classId == classId
            }?.courseId?.takeIf { it > 0L }
            if (detailCourseId != null) {
                if (detailResult.isMember && !isCloneSession && context != null) {
                    upsertGroupMappingInDataStore(context, httpClient.phoneNumber, detailGroup)
                }
                DiagnosticLogger.logFetch(
                    subCategory = "fetch.im_course_resolve",
                    message = "通过环信单群详情补齐 courseId=$detailCourseId",
                    fields = mapOf(
                        "classId" to classId,
                        "chatId" to chatId,
                        "courseId" to detailCourseId,
                        "groupType" to (detailGroup.groupType ?: -1),
                        "isMember" to detailResult.isMember,
                        "isCloneSession" to isCloneSession
                    )
                )
                return@withContext detailCourseId
            }
        }

        val now = System.currentTimeMillis()
        val shouldRefreshAllGroups =
            cached == null || cached.updatedAtMs == 0L ||
                now - cached.updatedAtMs > IM_GROUP_FALLBACK_REFRESH_COOLDOWN_MS
        if (!shouldRefreshAllGroups) return@withContext null

        val refreshedGroups = runCatching {
            getEasemobIMGroups(httpClient, httpClient.getIMConfig())
        }.onFailure {
            if (it is CancellationException) throw it
        }.getOrElse {
            runCatching {
                getEasemobIMGroups(httpClient, httpClient.getIMConfig(isForceRefresh = true))
            }.onFailure { retryError ->
                if (retryError is CancellationException) throw retryError
                DiagnosticLogger.logFetch(
                    subCategory = "fetch.im_course_resolve",
                    message = "刷新环信群聊列表补齐 courseId 失败: ${retryError.message}",
                    level = DiagnosticLevel.WARN,
                    fields = mapOf(
                        "classId" to classId,
                        "chatId" to (chatId ?: 0L),
                        "isCloneSession" to isCloneSession
                    )
                )
            }.getOrNull()
        } ?: return@withContext null

        val resolvedCourseId = findCourseIdInIMGroups(refreshedGroups, classId, chatId)
        if (resolvedCourseId != null) {
            val matchedGroup = refreshedGroups.firstOrNull { group ->
                group.courseId == resolvedCourseId &&
                    (classId <= 0 || group.classId == classId ||
                        (chatId != null && group.id == chatId.toString()))
            }
            if (!isCloneSession && context != null && matchedGroup != null) {
                upsertGroupMappingInDataStore(context, httpClient.phoneNumber, matchedGroup)
            }
            DiagnosticLogger.logFetch(
                subCategory = "fetch.im_course_resolve",
                message = "通过环信群聊列表补齐 courseId=$resolvedCourseId",
                fields = mapOf(
                    "classId" to classId,
                    "chatId" to (chatId ?: 0L),
                    "courseId" to resolvedCourseId,
                    "groupType" to (matchedGroup?.groupType ?: -1),
                    "isCloneSession" to isCloneSession
                )
            )
        }
        resolvedCourseId
    }

    suspend fun updateIMGroupClassId(
        courses: List<ChaoxingCourseEntity>,
        httpClient: ChaoxingHttpClient? = ChaoxingHttpClient.instance
    ): List<ChaoxingIMGroupClass> {
        requirePredictable(httpClient != null) { "客户端未初始化，无法获取群聊列表" }
        val now = System.currentTimeMillis()
        val freshCached = accountIMGroupsCache[httpClient.phoneNumber]?.takeIf {
            it.updatedAtMs > 0L && now - it.updatedAtMs <= IM_GROUP_FALLBACK_REFRESH_COOLDOWN_MS
        }
        val imGroups = freshCached?.groups
            ?: getEasemobIMGroups(httpClient, httpClient.getIMConfig())
        return buildIMGroupClassMappings(courses, imGroups)
    }

    suspend fun refreshIMGroupClassIds(
        context: Context,
        courses: List<ChaoxingCourseEntity>,
        httpClient: ChaoxingHttpClient? = ChaoxingHttpClient.instance,
        isCloneSession: Boolean = false
    ): List<ChaoxingIMGroupClass>? {
        val targetClient = httpClient ?: return null
        val now = System.currentTimeMillis()
        if (isCloneSession) {
            val cached = accountIMGroupsCache[targetClient.phoneNumber]
            if (cached != null && cached.updatedAtMs > 0L &&
                cached.updatedAtMs + IM_GROUP_CLASS_CACHE_INTERVAL > now
            ) {
                return null
            }
            val imGroups = getEasemobIMGroups(targetClient, targetClient.getIMConfig())
            return buildIMGroupClassMappings(courses, imGroups)
        }
        val dataStoreData = context.chaoxingDataStore.data.first()
        val lastUpdateTimestamp = dataStoreData.lastUpdateIMGroupClassTimestamp
        if (lastUpdateTimestamp + IM_GROUP_CLASS_CACHE_INTERVAL > now)
            return null
        val imGroupClassIds = updateIMGroupClassId(courses, targetClient)
        context.chaoxingDataStore.updateData { dataStore ->
            if (dataStore.loginSession.phoneNumber != targetClient.phoneNumber) {
                return@updateData dataStore
            }
            dataStore.toBuilder()
                .clearImGroupClassIds()
                .addAllImGroupClassIds(imGroupClassIds)
                .setLastUpdateIMGroupClassTimestamp(System.currentTimeMillis())
                .build()
        }
        return imGroupClassIds
    }

    fun getEasemobIMGroupsByChatIds(
        imGroupClasses: List<ChaoxingIMGroupClass>
    ): List<ChaoxingEasemobIMGroup> {
        return imGroupClasses.filter { it.chatIdCount > 0 }.flatMap { imGroupClass ->
            imGroupClass.chatIdList.map { chatId ->
                ChaoxingEasemobIMGroup(
                    chatName = imGroupClass.chatName,
                    id = chatId.toString(),
                    imageUrl = null,
                    classId = imGroupClass.classIdList.singleOrNull()?.toInt(),
                    courseId = imGroupClass.courseId.takeIf { it > 0L }
                )
            }
        }.distinctBy { it.id }
    }

    suspend fun getEasemobIMGroupsByClassIds(
        context: Context,
        classIds: List<Long>,
        isCloneSession: Boolean = false
    ): List<ChaoxingEasemobIMGroup> {
        if (classIds.isEmpty()) return emptyList()
        val targetClassIds = classIds.toSet()
        val targetPhone = ChaoxingHttpClient.getClientInstanceOrClone(isCloneSession)?.phoneNumber
        if (targetPhone != null) {
            val cachedMatches = accountIMGroupsCache[targetPhone]?.groups.orEmpty()
                .filter { group -> group.classId?.toLong() in targetClassIds }
                .distinctBy { it.id }
            if (cachedMatches.isNotEmpty() || isCloneSession) {
                return cachedMatches
            }
        } else if (isCloneSession) {
            return emptyList()
        }
        val imGroupClasses = context.chaoxingDataStore.data.first().imGroupClassIdsList.filter {
            it.classIdList.any { classId -> targetClassIds.contains(classId) }
        }
        return getEasemobIMGroupsByChatIds(imGroupClasses)
    }

    @Suppress("Deprecation")
    @Deprecated(
        message = "The service of im.chaoxing.com is no longer available. Please use the new interface based on easecdn.com. For more information, please refer to: https://github.com/aquamarine5/ChaoxingSignFaker/issues/188",
        level = DeprecationLevel.ERROR
    )
    suspend fun getIMGroups(
        httpClient: ChaoxingHttpClient,
        config: ChaoxingIMConfig
    ): List<ChaoxingIMGroup> {
        return withContext(Dispatchers.IO) {
            httpClient.newCall(
                Request.Builder().url(URL_IM_GROUPS).post(
                    FormBody.Builder()
                        .add("tuid", config.imTuid)
                        .add("puid", config.imPuid)
                        .add("token", config.imToken)
                        .build()
                )
                    .header("Accept", "application/json, text/javascript, */*; q=0.01")
                    .build()
            ).execute().use { response ->
                response.checkResponseThrowException()
                val responseBody = response.body.string()
                val json = JSONObject.parseObject(responseBody)
                val data = json.getJSONArray("data")
                return@use data.mapNotNull { runCatching { ChaoxingIMGroup.fromJson(it as JSONObject) }.getOrNull() }
            }
        }
    }


    @Suppress("Deprecation")
    @Deprecated(
        message = "The service of im.chaoxing.com is no longer available. Please use the new interface based on easecdn.com. For more information, please refer to: https://github.com/aquamarine5/ChaoxingSignFaker/issues/188",
        level = DeprecationLevel.ERROR
    )
    suspend fun getIMConfig(httpClient: ChaoxingHttpClient): ChaoxingIMConfig {
        return withContext(Dispatchers.IO) {
            httpClient.newCall(Request.Builder().url(URL_IM_ME).build()).execute().use { response ->
                val responseBody = response.body.string()

                fun extractSpan(id: String): String {
                    runCatching {
                        return """<span\s+id="$id"[^>]*>(.*?)</span>""".toRegex(RegexOption.DOT_MATCHES_ALL)
                            .find(responseBody)?.groupValues?.get(1)?.trim()!!
                    }.getOrElse {
                        throw ChaoxingIMConfigParseException(
                            id,
                            it.message,
                            throwable = it
                        )
                    }
                }

                val tuid = extractSpan("myTuid")
//                val img = extractSpan("myImg")
                val name = extractSpan("myName")
                val token = extractSpan("myToken")
                val puid = extractSpan("myPuid")
                val fid = extractSpan("myFid")
                return@use ChaoxingIMConfig("", name, token, tuid, puid, fid)
            }
        }
    }

    data class IMSignActivityInfo(
        val activeId: Long,
        val title: String,
        val classId: Int,
        val courseId: Long,
        val courseName: String,
        val startTimeTitle: String,
        val activeTypeName: String,
        val isUnsupportedLegacySign: Boolean = false
    )

    fun resolveImPassword(imEncryptedPassword: String): String =
        if (imEncryptedPassword.length >= 16)
            runCatching { desDecrypt(imEncryptedPassword) }.getOrElse { imEncryptedPassword }
        else imEncryptedPassword

    fun parseIMSignActivityInfo(attachObject: JSONObject): IMSignActivityInfo? {
        if (attachObject.getInteger("attachmentType") != 15) return null
        val signInfo = attachObject.getJSONObject("att_chat_course") ?: return null
        val activeId = signInfo.getLong("aid") ?: return null
        if (activeId == 0L) return null
        if (signInfo.getInteger("atype") != 2 && signInfo.getInteger("atype") != 74)
            return null
        val courseInfo = signInfo.getJSONObject("courseInfo")
        return IMSignActivityInfo(
            activeId,
            signInfo.getString("title") ?: "",
            extractClassIdFromCourseInfo(courseInfo) ?: 0,
            extractCourseIdFromCourseInfo(courseInfo) ?: 0L,
            courseInfo?.getString("coursename") ?: "",
            signInfo.getString("subTitle") ?: "",
            signInfo.getString("atypeName") ?: "",
            isUnsupportedLegacySign = courseInfo == null
        )
    }

    fun buildSignActivityEntity(
        scope: CoroutineScope,
        activity: IMSignActivityInfo,
        messageTimestamp: Long,
        chatId: Long? = null,
        isCloneSession: Boolean = false
    ): ChaoxingGroupSignActivityEntity {
        val signTarget =
            scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                if (activity.isUnsupportedLegacySign)
                    return@async ChaoxingSignHelper.resolveLegacyIMSignTarget(
                        activity.activeId,
                        chatId,
                        isCloneSession
                    )
                ChaoxingSignHelper.resolveIMSignTarget(
                    activity.activeTypeName,
                    activity.activeId,
                    activity.classId,
                    activity.courseId,
                    isCloneSession
                )
            }
        return ChaoxingGroupSignActivityEntity(
            signTarget,
            activity.title,
            activity.activeId,
            activity.classId,
            activity.courseId,
            activity.courseName,
            activity.startTimeTitle,
            activity.activeTypeName,
            activity.isUnsupportedLegacySign,
            messageTimestamp
        )
    }

    fun parseIMMessageBody(
        scope: CoroutineScope,
        imMessages: List<Pair<Meta, MessageBody>>,
        isCloneSession: Boolean = false,
        fallbackGroup: ChaoxingEasemobIMGroup? = null
    ): List<ChaoxingGroupSignActivityEntity> =
        imMessages.mapNotNull { (meta, messageBody) ->
            val chatId = messageBody.to?.name?.substringBefore("@")?.toLongOrNull()
                ?: fallbackGroup?.id?.toLongOrNull()
            messageBody.extList?.firstOrNull { it.key == "attachment" }?.let { ext ->
                runCatching {
                    parseIMSignActivityInfo(JSONObject.parseObject(ext.stringValue))
                }.getOrNull()?.let { parsedActivity ->
                    val activity = if (!parsedActivity.isUnsupportedLegacySign && fallbackGroup != null) {
                        parsedActivity.copy(
                            classId = parsedActivity.classId.takeIf { it > 0 }
                                ?: fallbackGroup.classId ?: 0,
                            courseId = parsedActivity.courseId.takeIf { it > 0L }
                                ?: fallbackGroup.courseId ?: 0L
                        )
                    } else {
                        parsedActivity
                    }
                    buildSignActivityEntity(scope, activity, meta.field4, chatId, isCloneSession)
                }
            }
        }

    suspend fun fetchIMHistoryMessages(
        imGroup: ChaoxingEasemobIMGroup,
        httpClient: ChaoxingHttpClient,
        imConfig: ChaoxingEasemobIMConfig,
        scope: CoroutineScope,
        isCloneSession: Boolean = false
    ): List<ChaoxingGroupSignActivityEntity> {
        return withContext(Dispatchers.IO) {
            httpClient.newCall(
                Request.Builder().post(
                    JSONObject()
                        .fluentPut("end", "-1")
                        .fluentPut(
                            "queue", "${imGroup.id}@conference.easemob.com"
                        )
                        .fluentPut("start", "-1").toString()
                        .toRequestBody("text/plain;charset=UTF-8".toMediaType())
                )
                    .addHeader("Authorization", "Bearer ${imConfig.accessToken}")
                    .header("User-Agent", USER_AGENT_EASEMOB)
                    .url(URL_MESSAGE_ROAMING.format(imConfig.username))
                    .build()
            ).execute().use { response ->
                response.checkResponseThrowException()
                val responseBody = response.body.string()
                val json = JSON.parseObject(responseBody)
                val data = json.getJSONObject("data")
                val messages = data.getJSONArray("msgs")
                val resultList = mutableListOf<Pair<Meta, MessageBody>>()
                for (i in messages.indices) {
                    val msgObj = messages.getJSONObject(i)
                    val msgStr = msgObj.getString("msg")
                    val msgBytes = Base64.decode(msgStr, Base64.DEFAULT)
                    val meta = Meta.parseFrom(msgBytes)
                    val messageBody = MessageBody.parseFrom(meta.field6)
                    resultList.add(meta to messageBody)
                }
                return@use parseIMMessageBody(
                    scope,
                    resultList,
                    isCloneSession,
                    fallbackGroup = imGroup
                ).distinctBy { it.activeId }
            }
        }
    }

    private val START_TIME_TITLE_PATTERN =
        """(?:(\d{2,4})-)?(\d{1,2})-(\d{1,2}) (\d{1,2}):(\d{1,2})""".toRegex()

    private fun startTimeTitleSortKey(title: String): List<Int>? {
        val groups = START_TIME_TITLE_PATTERN.find(title)?.groupValues ?: return null
        val year = groups[1].toIntOrNull() ?: Int.MIN_VALUE
        val rest = groups.drop(2).map { it.toIntOrNull() ?: return null }
        if (rest.size != 4) return null
        return listOf(year) + rest
    }

    suspend fun fetchIMHistoryMessages(
        imGroups: List<ChaoxingEasemobIMGroup>,
        httpClient: ChaoxingHttpClient,
        imConfig: ChaoxingEasemobIMConfig,
        scope: CoroutineScope,
        isCloneSession: Boolean = false
    ): List<ChaoxingGroupSignActivityEntity> {
        return coroutineScope {
            imGroups.map { group ->
                async {
                    fetchIMHistoryMessages(group, httpClient, imConfig, scope, isCloneSession)
                }
            }.awaitAll()
        }.flatten()
            .distinctBy { it.activeId }
            .sortedWith(
                compareBy(
                    { startTimeTitleSortKey(it.startTimeTitle) == null },
                    { startTimeTitleSortKey(it.startTimeTitle)?.getOrNull(0) },
                    { startTimeTitleSortKey(it.startTimeTitle)?.getOrNull(1) },
                    { startTimeTitleSortKey(it.startTimeTitle)?.getOrNull(2) },
                    { startTimeTitleSortKey(it.startTimeTitle)?.getOrNull(3) },
                    { startTimeTitleSortKey(it.startTimeTitle)?.getOrNull(4) },
                    { it.startTimeTitle }
                )
            )
    }

    @Suppress("Deprecation")
    @Deprecated(
        message = "The service of im.chaoxing.com is no longer available. Please use the new interface based on easecdn.com. For more information, please refer to: https://github.com/aquamarine5/ChaoxingSignFaker/issues/188",
        level = DeprecationLevel.ERROR
    )
    suspend fun fetchIMHistoryMessages(
        imGroup: ChaoxingIMGroup,
        httpClient: ChaoxingHttpClient,
        imConfig: ChaoxingIMConfig,
        scope: CoroutineScope,
        isCloneSession: Boolean = false
    ): List<ChaoxingGroupSignActivityEntity> {
        return withContext(Dispatchers.IO) {
            httpClient.newCall(
                Request.Builder().post(
                    JSONObject()
                        .fluentPut("end", "-1")
                        .fluentPut(
                            "queue", if (imGroup.isGroup) {
                                "${imGroup.chatId}@conference.easemob.com"
                            } else {
                                "${imGroup.chatId}@easemob.com"
                            }
                        )
                        .fluentPut("start", "-1").toString()
                        .toRequestBody("text/plain;charset=UTF-8".toMediaType())
                )
                    .addHeader("Authorization", "Bearer ${imConfig.imToken}")
                    .url(URL_MESSAGE_ROAMING.format(imConfig.imTuid))
                    .build()
            ).execute().use { response ->
                response.checkResponseThrowException()
                val responseBody = response.body.string()
                val json = JSON.parseObject(responseBody)
                val data = json.getJSONObject("data")
                val messages = data.getJSONArray("msgs")
                val resultList = mutableListOf<Pair<Meta, MessageBody>>()
                for (i in messages.indices) {
                    val msgObj = messages.getJSONObject(i)
                    val msgStr = msgObj.getString("msg")
                    val msgBytes = Base64.decode(msgStr, Base64.DEFAULT)
                    val meta = Meta.parseFrom(msgBytes)
                    val messageBody = MessageBody.parseFrom(meta.field6)
                    resultList.add(meta to messageBody)
                }
                return@use parseIMMessageBody(scope, resultList, isCloneSession)
            }
        }
    }
}