package com.lemonkids.shared.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

@Serializable
data class Task(
    @SerialName("id") val id: String = "",
    @SerialName("family_id") val familyId: String = "",
    @SerialName("title") val title: String = "",
    @SerialName("description") val description: String = "",
    @SerialName("child_id") val childId: String = "",
    @SerialName("created_by") val createdBy: String = "",
    @SerialName("status") val status: TaskStatus = TaskStatus.PENDING,
    /** 创建时记录的展示分组；任务端继续仅使用此快照字段分组。 */
    @SerialName("category") val category: String = "默认",
    /** 创建来源，仅供家长端追溯、分类改名和去重使用；任务端不依赖它们。 */
    @SerialName("source_category_id") val sourceCategoryId: String? = null,
    @SerialName("source_template_id") val sourceTemplateId: String? = null,
    /** 创建时的领域快照；旧实例可为空。 */
    @SerialName("growth_domain") val growthDomain: String? = null,
            @SerialName("due_date") val dueDate: String = "",
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("due_time") val dueTime: String? = null,    @SerialName("reward_points") val rewardPoints: Int = 5,
    @SerialName("penalty_points") val penaltyPoints: Int = 2,
    @SerialName("require_photo") val requirePhoto: Boolean = false,
    /** 重复任务所属系列；空值表示一次性任务。系列中的每一天仍是独立任务，保留完成历史。 */
    @SerialName("recurrence_series_id") val recurrenceSeriesId: String? = null,
    @SerialName("recurrence_type") val recurrenceType: TaskRecurrenceType = TaskRecurrenceType.NONE,
    /** 每周重复时的星期，1=周一…7=周日；其它重复类型为空。 */
    @SerialName("recurrence_weekdays") val recurrenceWeekdays: List<Int> = emptyList(),
    @SerialName("recurrence_end_date") val recurrenceEndDate: String? = null,
    @SerialName("completed_at") val completedAt: String? = null,
    @SerialName("verified_at") val verifiedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    /** 同孩子当日任务展示顺序（从 0 开始升序）；旧数据反序列化默认 0。 */
    @SerialName("sort_order") val sortOrder: Int = 0,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
enum class TaskStatus {
    @SerialName("pending") PENDING,
    @SerialName("done") DONE,
    @SerialName("verified") VERIFIED,
    @SerialName("expired") EXPIRED,
    @SerialName("rejected") REJECTED
}

@Serializable
enum class TaskRecurrenceType {
    @SerialName("none") NONE,
    @SerialName("daily") DAILY,
    @SerialName("weekdays") WEEKDAYS,
    @SerialName("weekly") WEEKLY
}

// @Serializable
// enum class TaskCategory {
//     @SerialName("study") STUDY,
//     @SerialName("chore") CHORE,
//     @SerialName("reading") READING,
//     @SerialName("exercise") EXERCISE,
//     @SerialName("other") OTHER
// }
