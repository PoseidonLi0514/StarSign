package io.starsign.app.api

import com.alibaba.fastjson2.JSONObject
import io.starsign.app.datastore.ChaoxingIMGroupClass
import io.starsign.app.entity.ChaoxingCourseEntity
import io.starsign.app.entity.ChaoxingEasemobIMGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomClassRecognitionTest {

    @Test
    fun parseEasemobIMGroupExtractsCustomClassWithTrailingSpaceCourseId() {
        val rawGroup = JSONObject.parseObject(
            """
            {
              "id": "332370662195201",
              "name": "学习小组",
              "description": "{\"groupType\":104,\"silent\":0,\"showQRCode\":1,\"courseInfo\":{\"classid\":161303775,\"courseid \":269914965,\"coursename\":\"学习小组\",\"imageUrl\":\"https://example.com/a.jpg\"}}"
            }
            """.trimIndent()
        )

        val group = ChaoxingIMHelper.parseEasemobIMGroup(rawGroup)
        assertNotNull(group)
        assertEquals("332370662195201", group!!.id)
        assertEquals("学习小组", group.chatName)
        assertEquals(104, group.groupType)
        assertEquals(161303775, group.classId)
        assertEquals(269914965L, group.courseId)
        assertEquals("https://example.com/a.jpg", group.imageUrl)
    }

    @Test
    fun parseEasemobIMGroupDetailSupportsArrayAndObjectWrappers() {
        val arrayWrapped = """
            {
              "data": [
                {
                  "id": "332370662195201",
                  "name": "学习小组",
                  "description": "{\"groupType\":104,\"courseInfo\":{\"classid\":161303775,\"courseid \":269914965}}"
                }
              ]
            }
        """.trimIndent()
        val parsedArray = ChaoxingIMHelper.parseEasemobIMGroupDetailResponse(arrayWrapped)
        assertEquals(269914965L, parsedArray?.courseId)
        assertEquals(161303775, parsedArray?.classId)

        val objectWrapped = """
            {
              "data": {
                "id": "332370662195201",
                "name": "学习小组",
                "description": "{\"groupType\":104,\"courseInfo\":{\"classid\":161303775,\"courseid\":269914965}}"
              }
            }
        """.trimIndent()
        val parsedObject = ChaoxingIMHelper.parseEasemobIMGroupDetailResponse(objectWrapped)
        assertEquals(269914965L, parsedObject?.courseId)
        assertEquals(161303775, parsedObject?.classId)
    }

    @Test
    fun parseIMSignActivityInfoHandlesTrailingSpaceCourseId() {
        val attach = JSONObject.parseObject(
            """
            {
              "attachmentType": 15,
              "att_chat_course": {
                "aid": 6000192806601,
                "atype": 2,
                "title": "学习",
                "subTitle": "12-25 11:17",
                "atypeName": "二维码签到",
                "courseInfo": {
                  "classid": 161303775,
                  "courseid ": 269914965,
                  "coursename": "学习小组"
                }
              }
            }
            """.trimIndent()
        )

        val info = ChaoxingIMHelper.parseIMSignActivityInfo(attach)
        assertNotNull(info)
        assertEquals(161303775, info!!.classId)
        assertEquals(269914965L, info.courseId)
        assertFalse(info.isUnsupportedLegacySign)
    }

    @Test
    fun buildIMGroupClassMappingsPreservesNormalCoursesAndIsolatesDuplicateNamedCustomClasses() {
        val courses = listOf(
            ChaoxingCourseEntity(
                courseName = "高等数学A(Ⅰ)",
                teacherName = "张老师",
                courseId = 265961561L,
                classId = 151599194,
                className = "高等数学A(Ⅰ)",
                imageUrl = "",
                schools = "西电"
            )
        )
        val imGroups = listOf(
            ChaoxingEasemobIMGroup(
                chatName = "高等数学A(Ⅰ)",
                id = "323444855078914",
                imageUrl = null,
                groupType = 101,
                classId = 151599194,
                courseId = 265961561L
            ),
            ChaoxingEasemobIMGroup(
                chatName = "学习小组",
                id = "332370662195201",
                imageUrl = null,
                groupType = 104,
                classId = 161303775,
                courseId = 269914965L
            ),
            ChaoxingEasemobIMGroup(
                chatName = "学习小组",
                id = "332370662195999",
                imageUrl = null,
                groupType = 104,
                classId = 161303999,
                courseId = 269914999L
            )
        )

        val mappings = ChaoxingIMHelper.buildIMGroupClassMappings(courses, imGroups)
        assertEquals(3, mappings.size)
        assertEquals(
            265961561L,
            ChaoxingIMHelper.findCourseIdInStoredMappings(mappings, 151599194, null)
        )
        assertEquals(
            269914965L,
            ChaoxingIMHelper.findCourseIdInStoredMappings(mappings, 161303775, null)
        )
        assertEquals(
            269914999L,
            ChaoxingIMHelper.findCourseIdInStoredMappings(mappings, 161303999, null)
        )
        assertEquals(
            269914965L,
            ChaoxingIMHelper.findCourseIdInStoredMappings(mappings, 0, 332370662195201L)
        )
    }

    @Test
    fun findCourseIdInIMGroupsMatchesClassIdAndRejectsMismatchedClassForChatId() {
        val groups = listOf(
            ChaoxingEasemobIMGroup(
                chatName = "学习小组",
                id = "332370662195201",
                imageUrl = null,
                groupType = 104,
                classId = 161303775,
                courseId = 269914965L
            )
        )
        assertEquals(269914965L, ChaoxingIMHelper.findCourseIdInIMGroups(groups, 161303775, null))
        assertEquals(
            269914965L,
            ChaoxingIMHelper.findCourseIdInIMGroups(groups, 0, 332370662195201L)
        )
        assertNull(ChaoxingIMHelper.findCourseIdInIMGroups(groups, 999999, 332370662195201L))
    }

    @Test
    fun findCourseIdInStoredMappingsPrefersSingleClassExactEntry() {
        val multiClass = ChaoxingIMGroupClass.newBuilder()
            .addAllClassId(listOf(111L, 222L))
            .setCourseId(1001L)
            .addChatId(5001L)
            .setChatName("同名课")
            .build()
        val singleClass = ChaoxingIMGroupClass.newBuilder()
            .addClassId(222L)
            .setCourseId(2002L)
            .addChatId(5002L)
            .setChatName("同名课")
            .build()

        assertEquals(
            2002L,
            ChaoxingIMHelper.findCourseIdInStoredMappings(listOf(multiClass, singleClass), 222, null)
        )
    }

    @Test
    fun parseSquareCourseMembershipResultHandlesAllServerResponses() {
        val enrolled = """
            {"result":1,"data":{"classId":161303775,"courseId":269914965,"courseName":"学习小组"}}
        """.trimIndent()
        assertEquals(
            true,
            ChaoxingCourseHelper.parseSquareCourseMembershipResult(enrolled, 161303775)
        )
        assertEquals(
            false,
            ChaoxingCourseHelper.parseSquareCourseMembershipResult(enrolled, 151597236)
        )

        val notEnrolled = """{"result":0,"msg":"无效的用户"}"""
        assertEquals(
            false,
            ChaoxingCourseHelper.parseSquareCourseMembershipResult(notEnrolled, 161303775)
        )

        val emptyCourse = """{"result":0,"msg":"课程为空"}"""
        assertNull(ChaoxingCourseHelper.parseSquareCourseMembershipResult(emptyCourse, 161303775))

        val unauthenticated = """{"result":0,"msg":"请先登录"}"""
        assertNull(
            ChaoxingCourseHelper.parseSquareCourseMembershipResult(unauthenticated, 161303775)
        )

        assertNull(ChaoxingCourseHelper.parseSquareCourseMembershipResult("not-json", 161303775))
    }

    @Test
    fun extractChatIdFromActivityInfoHandlesChartIdTypoAndInvalidValues() {
        val activity = JSONObject.parseObject(
            """{"clazzid":161303775,"chartid":"332370662195201","courseId":null}"""
        )
        assertEquals(332370662195201L, ChaoxingSignHelper.extractChatIdFromActivityInfo(activity))

        val signDetail = JSONObject.parseObject("""{"chartId":332370662195201}""")
        assertEquals(332370662195201L, ChaoxingSignHelper.extractChatIdFromActivityInfo(signDetail))

        val empty = JSONObject.parseObject("""{"chartid":"","chatid":0}""")
        assertNull(ChaoxingSignHelper.extractChatIdFromActivityInfo(empty))
        assertTrue(ChaoxingSignHelper.extractChatIdFromActivityInfo(null) == null)
    }

    @Test
    fun parseClassMetadataResponseExtractsCourseIdAndChatIdForCustomClass() {
        val response = """
            {"data":[{"chatid":"332370662195201","name":"学习小组","id":161303775,"courseid":269914965,"bbsid":"2f0a44d210cd60bd6dae0316a5df14ea"}]}
        """.trimIndent()
        val metadata = ChaoxingCourseHelper.parseClassMetadataResponse(response, 161303775)
        assertNotNull(metadata)
        assertEquals(161303775, metadata!!.classId)
        assertEquals(269914965L, metadata.courseId)
        assertEquals(332370662195201L, metadata.chatId)
        assertEquals("学习小组", metadata.name)

        assertNull(ChaoxingCourseHelper.parseClassMetadataResponse(response, 999999))
        assertNull(ChaoxingCourseHelper.parseClassMetadataResponse("""{"data":[{}]}""", 161303775))
    }

    @Test
    fun parseEasemobIMGroupDetailResultDetectsNonMemberPermission() {
        val nonMemberResponse = """
            {
              "data": [
                {
                  "id": "332370662195201",
                  "name": "学习小组",
                  "permission": "none",
                  "public": true,
                  "description": "{\"groupType\":104,\"courseInfo\":{\"classid\":161303775,\"courseid \":269914965}}"
                }
              ]
            }
        """.trimIndent()
        val nonMember = ChaoxingIMHelper.parseEasemobIMGroupDetailResult(nonMemberResponse)
        assertNotNull(nonMember)
        assertFalse(nonMember!!.isMember)
        assertEquals(269914965L, nonMember.group.courseId)

        val memberResponse = """
            {
              "data": [
                {
                  "id": "332370662195201",
                  "name": "学习小组",
                  "permission": "member",
                  "description": "{\"groupType\":104,\"courseInfo\":{\"classid\":161303775,\"courseid \":269914965}}"
                }
              ]
            }
        """.trimIndent()
        val member = ChaoxingIMHelper.parseEasemobIMGroupDetailResult(memberResponse)
        assertNotNull(member)
        assertTrue(member!!.isMember)
    }

    @Test
    fun buildCustomClassCoursesOnlyIncludesMissingGroupType104Entries() {
        val groups = listOf(
            ChaoxingEasemobIMGroup(
                chatName = "高等数学A(Ⅰ)",
                id = "323444855078914",
                imageUrl = "https://example.com/math.jpg",
                groupType = 101,
                classId = 151599194,
                courseId = 265961561L
            ),
            ChaoxingEasemobIMGroup(
                chatName = "已结课普通班",
                id = "323444855078999",
                imageUrl = null,
                groupType = 101,
                classId = 151599999,
                courseId = 265961999L
            ),
            ChaoxingEasemobIMGroup(
                chatName = "学习小组",
                id = "332370662195201",
                imageUrl = "https://example.com/group.jpg",
                groupType = 104,
                classId = 161303775,
                courseId = 269914965L
            ),
            ChaoxingEasemobIMGroup(
                chatName = "学习小组重复群",
                id = "332370662195202",
                imageUrl = null,
                groupType = 104,
                classId = 161303775,
                courseId = 269914965L
            ),
            ChaoxingEasemobIMGroup(
                chatName = "纯聊天群无课程信息",
                id = "332370662195203",
                imageUrl = null,
                groupType = 104,
                classId = null,
                courseId = null
            )
        )

        val courses = ChaoxingIMHelper.buildCustomClassCourses(
            imGroups = groups,
            existingClassIds = setOf(151599194),
            isCloneSession = true
        )
        assertEquals(1, courses.size)
        val item = courses.single()
        assertEquals("学习小组", item.courseName)
        assertEquals(269914965L, item.courseId)
        assertEquals(161303775, item.classId)
        assertEquals("https://example.com/group.jpg", item.imageUrl)
        assertEquals("自定义班级", item.schools)
        assertTrue(item.isCloneSession)
    }
}
