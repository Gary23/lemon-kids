package com.lemonkids.parent.feature.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lemonkids.shared.model.Category
import com.lemonkids.shared.model.CategoryTaskTemplate
import com.lemonkids.shared.model.TaskRecurrenceType
import com.lemonkids.shared.model.TaskTemplate
import com.lemonkids.shared.model.TaskStatus
import com.lemonkids.shared.repository.ChildUserInfo
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditScreen(
    taskId: String?,
    onBack: () -> Unit,
    viewModel: TasksViewModel = hiltViewModel()
) {
    val isNew = taskId == null || taskId == "new"
    val uiState by viewModel.uiState.collectAsState()

    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var selectedCategoryName by remember { mutableStateOf("默认") }
    var pointsText by remember { mutableStateOf("5") }
    var dueDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var endDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var selectedChildId by remember { mutableStateOf("") }
    var selectedCategoryId by remember { mutableStateOf("") }
    var selectedTemplateId by remember { mutableStateOf("") }
    var selectedPackageTemplateIds by remember { mutableStateOf(emptySet<String>()) }
    var selectionCategoryId by remember { mutableStateOf("") }
    var knownPackageTemplateIds by remember { mutableStateOf(emptySet<String>()) }
    var recurrenceType by remember { mutableStateOf(TaskRecurrenceType.NONE) }
    var recurrenceWeekdays by remember { mutableStateOf(emptySet<Int>()) }
    var growthDomain by remember { mutableStateOf<String?>(null) }

    var pickingDateField by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(taskId) {
        if (!isNew) {
            viewModel.loadTaskForEdit(taskId)
        } else {
            viewModel.initNewTask()
            if (uiState.childUsers.isNotEmpty() && selectedChildId.isEmpty()) {
                selectedChildId = uiState.childUsers.first().uid
            }
        }
    }

    LaunchedEffect(uiState.editingTask) {
        uiState.editingTask?.let { data ->
            title = data.title
            description = data.description
            selectedCategoryName = data.categoryName
            pointsText = data.rewardPoints.toString()
            dueDate = data.dueDate.ifEmpty { LocalDate.now().toString() }
            endDate = data.endDate.ifEmpty { data.dueDate.ifEmpty { LocalDate.now().toString() } }
            selectedChildId = data.childId
            recurrenceType = data.recurrenceType
            recurrenceWeekdays = data.recurrenceWeekdays
            growthDomain = data.growthDomain
        }
    }

    LaunchedEffect(uiState.childUsers) {
        if (isNew && selectedChildId.isEmpty() && uiState.childUsers.isNotEmpty()) {
            selectedChildId = uiState.childUsers.first().uid
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, uiState.sourceLoadError) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && uiState.sourceLoadError != null) viewModel.retrySources()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val packageTemplateIds = uiState.categoryTaskTemplates
        .filter { it.categoryId == selectedCategoryId }
        .map { it.templateId }
        .filter { id -> uiState.taskTemplates.any { it.id == id } }
        .toSet()
    LaunchedEffect(selectedCategoryId, packageTemplateIds) {
        if (selectionCategoryId != selectedCategoryId) {
            selectedPackageTemplateIds = packageTemplateIds
            selectionCategoryId = selectedCategoryId
        } else {
            selectedPackageTemplateIds = (selectedPackageTemplateIds intersect packageTemplateIds) +
                (packageTemplateIds - knownPackageTemplateIds)
        }
        knownPackageTemplateIds = packageTemplateIds
    }

    val points = pointsText.toIntOrNull() ?: 0
    val hasValidSource = selectedTemplateId.isNotBlank() ||
        (selectedCategoryId.isNotBlank() && (selectedPackageTemplateIds intersect packageTemplateIds).isNotEmpty())

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(if (isNew) "新建任务" else "编辑任务", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                windowInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp)
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                if (isNew) {
                    TaskSourceSelector(
                        categories = uiState.categories,
                        templates = uiState.taskTemplates,
                        categoryTaskTemplates = uiState.categoryTaskTemplates,
                        selectedCategoryId = selectedCategoryId,
                        selectedTemplateId = selectedTemplateId,
                        selectedPackageTemplateIds = selectedPackageTemplateIds,
                        onPackageTemplateChecked = { id, checked ->
                            selectedPackageTemplateIds = if (checked) selectedPackageTemplateIds + id else selectedPackageTemplateIds - id
                        },
                        onCategorySelected = { categoryId ->
                            selectedCategoryId = categoryId
                            selectedTemplateId = ""
                            selectedPackageTemplateIds = uiState.categoryTaskTemplates
                                .filter { it.categoryId == categoryId }
                                .map { it.templateId }
                                .filter { id -> uiState.taskTemplates.any { it.id == id } }
                                .toSet()
                            selectionCategoryId = categoryId
                            knownPackageTemplateIds = selectedPackageTemplateIds
                        },
                        onTemplateSelected = { templateId ->
                            selectedTemplateId = templateId
                            selectedCategoryId = ""
                            selectedPackageTemplateIds = emptySet()
                        }
                    )
                    if (uiState.sourceLoading) Text("正在加载分类和任务…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    uiState.sourceLoadError?.let { error ->
                        Text(error, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = viewModel::retrySources) { Text("重试加载") }
                    }
                    Spacer(Modifier.height(16.dp))
                } else {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("任务标题") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(16.dp))
                    val canEditDescription = uiState.editingTask?.let { task ->
                        task.status == TaskStatus.PENDING && runCatching {
                            LocalDate.parse(task.dueDate) >= LocalDate.now(ZoneId.of("Asia/Shanghai"))
                        }.getOrDefault(false)
                    } == true
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("当天任务描述") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        readOnly = !canEditDescription,
                        supportingText = if (canEditDescription) null else ({ Text("历史或已完成任务仅可查看") })
                    )
                    Spacer(Modifier.height(16.dp))
                }

                ChildSelector(
                    children = uiState.childUsers,
                    selectedChildId = selectedChildId,
                    onChildSelected = { selectedChildId = it }
                )
                Spacer(Modifier.height(12.dp))

                if (!isNew) {
                    OutlinedTextField(
                        value = selectedCategoryName.ifBlank { "其他" },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("展示分类") },
                        supportingText = { Text("具体任务创建后不再调整分类") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(value = pointsText, onValueChange = { newVal -> if (newVal.isEmpty() || newVal.all { it.isDigit() }) pointsText = newVal }, label = { Text("⭐ 完成可得积分") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    Spacer(Modifier.height(12.dp))
                }

                DateField(label = if (isNew) "开始日期" else "任务日期", dateStr = dueDate, onClick = { pickingDateField = "start" })
                Spacer(Modifier.height(12.dp))

                // 单次任务可一次创建多个独立日期；重复任务则在日期范围内生成日程。
                if (isNew) {
                    DateField(
                        label = if (recurrenceType == TaskRecurrenceType.NONE) "结束日期（可选）" else "重复至",
                        dateStr = endDate,
                        onClick = { pickingDateField = "end" }
                    )
                    Spacer(Modifier.height(12.dp))
                }

                if (isNew) {
                    RecurrenceSelector(
                        recurrenceType = recurrenceType,
                        weekdays = recurrenceWeekdays,
                        onTypeChanged = { type ->
                            recurrenceType = type
                            if (type != TaskRecurrenceType.WEEKLY) recurrenceWeekdays = emptySet()
                            if (type != TaskRecurrenceType.NONE && endDate == dueDate) {
                                endDate = runCatching { LocalDate.parse(dueDate).plusMonths(3).toString() }.getOrDefault(endDate)
                            }
                        },
                        onWeekdaysChanged = { recurrenceWeekdays = it }
                    )
                    Spacer(Modifier.height(12.dp))
                } else if (recurrenceType != TaskRecurrenceType.NONE) {
                    Text("保存后将更新该重复日程中尚未完成的未来任务", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                }

                uiState.errorMessage?.let { msg ->
                    Text(msg, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                }

                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = {
                        if ((if (isNew) hasValidSource else title.isNotBlank()) && selectedChildId.isNotBlank() && (isNew || points > 0)) {
                            if (isNew) {
                                viewModel.createTask(
                                    categoryId = selectedCategoryId.ifBlank { null },
                                    templateId = selectedTemplateId.ifBlank { null },
                                    selectedTemplateIds = selectedCategoryId.takeIf { it.isNotBlank() }
                                        ?.let { (selectedPackageTemplateIds intersect packageTemplateIds).sorted() },
                                    endDate = endDate,
                                    dueDate = dueDate,
                                    childId = selectedChildId,
                                    recurrenceType = recurrenceType,
                                    recurrenceWeekdays = recurrenceWeekdays,
                                    onDone = { onBack() }
                                )
                            } else {
                                viewModel.updateTask(
                                    taskId = taskId!!,
                                    title = title.trim(),
                                    description = description,
                                    endDate = endDate,
                                    rewardPoints = points,
                                    penaltyPoints = uiState.editingTask?.penaltyPoints ?: 2,
                                    dueDate = dueDate,
                                    dueTime = uiState.editingTask?.dueTime,
                                    childId = selectedChildId,
                                    categoryName = selectedCategoryName,
                                    growthDomain = growthDomain,
                                    recurrenceType = recurrenceType,
                                    recurrenceWeekdays = recurrenceWeekdays,
                                    onDone = { onBack() }
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    enabled = (if (isNew) hasValidSource else title.isNotBlank()) && selectedChildId.isNotBlank() && (isNew || points > 0) &&
                        (recurrenceType != TaskRecurrenceType.WEEKLY || recurrenceWeekdays.isNotEmpty()) && !uiState.isLoading && !uiState.isSavingEdit
                ) {
                    if (uiState.isLoading || uiState.isSavingEdit) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Text("保存任务")
                    }
                }

                Spacer(Modifier.height(32.dp))
            }
        }

        // DatePicker 对话框
        if (pickingDateField != null) {
            val targetDate = if (pickingDateField == "start") dueDate else endDate
            DatePickerDialog(
                onDismissRequest = { pickingDateField = null },
                confirmButton = { TextButton(onClick = { pickingDateField = null }) { Text("确定") } },
                dismissButton = { TextButton(onClick = { pickingDateField = null }) { Text("取消") } }
            ) {
                val datePickerState = rememberDatePickerState(
                    initialSelectedDateMillis = try {
                        LocalDate.parse(targetDate)
                            .atStartOfDay(ZoneId.systemDefault())
                            .toInstant()
                            .toEpochMilli()
                    } catch (_: Exception) { null }
                )
                DatePicker(state = datePickerState)
                LaunchedEffect(datePickerState.selectedDateMillis) {
                    datePickerState.selectedDateMillis?.let { millis ->
                        val picked = Instant.ofEpochMilli(millis)
                            .atZone(ZoneId.systemDefault())
                            .toLocalDate()
                            .toString()
                        if (pickingDateField == "start") {
                            dueDate = picked
                            val end = try { LocalDate.parse(endDate) } catch (_: Exception) { null }
                            val start = LocalDate.parse(picked)
                            if (end == null || end.isBefore(start)) endDate = picked
                        } else {
                            endDate = picked
                        }
                    }
                }
            }
        }

    }

}

@Composable
private fun RecurrenceSelector(
    recurrenceType: TaskRecurrenceType,
    weekdays: Set<Int>,
    onTypeChanged: (TaskRecurrenceType) -> Unit,
    onWeekdaysChanged: (Set<Int>) -> Unit
) {
    Column {
        Text("重复", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            listOf(
                TaskRecurrenceType.NONE to "不重复",
                TaskRecurrenceType.DAILY to "每天",
                TaskRecurrenceType.WEEKDAYS to "工作日",
                TaskRecurrenceType.WEEKLY to "每周"
            ).forEach { (type, label) ->
                FilterChip(selected = recurrenceType == type, onClick = { onTypeChanged(type) }, label = { Text(label) })
            }
        }
        if (recurrenceType == TaskRecurrenceType.WEEKLY) {
            Spacer(Modifier.height(8.dp))
            Text("选择星期", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                listOf("一", "二", "三", "四", "五", "六", "日").forEachIndexed { index, label ->
                    val weekday = index + 1
                    FilterChip(
                        selected = weekday in weekdays,
                        onClick = {
                            onWeekdaysChanged(if (weekday in weekdays) weekdays - weekday else weekdays + weekday)
                        },
                        label = { Text(label) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TaskSourceSelector(
    categories: List<Category>,
    templates: List<TaskTemplate>,
    categoryTaskTemplates: List<CategoryTaskTemplate>,
    selectedCategoryId: String,
    selectedTemplateId: String,
    selectedPackageTemplateIds: Set<String>,
    onPackageTemplateChecked: (String, Boolean) -> Unit,
    onCategorySelected: (String) -> Unit,
    onTemplateSelected: (String) -> Unit
) {
    var categoryExpanded by remember { mutableStateOf(false) }
    var templateExpanded by remember { mutableStateOf(false) }
    val selectedCategory = categories.find { it.id == selectedCategoryId }
    val selectedTemplate = templates.find { it.id == selectedTemplateId }
    val categoryTemplateIds = categoryTaskTemplates
        .filter { it.categoryId == selectedCategoryId }
        .map { it.templateId }
    val categoryTemplates = categoryTemplateIds.mapNotNull { id -> templates.find { it.id == id } }.distinctBy { it.id }

    Column {
        Text("创建来源", fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        ExposedDropdownMenuBox(expanded = categoryExpanded, onExpandedChange = { categoryExpanded = !categoryExpanded }) {
            OutlinedTextField(
                value = selectedCategory?.name ?: "选择分类任务包",
                onValueChange = {}, readOnly = true, label = { Text("分类") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(categoryExpanded) },
                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = categories.isNotEmpty()).fillMaxWidth(),
                enabled = categories.isNotEmpty()
            )
            ExposedDropdownMenu(expanded = categoryExpanded, onDismissRequest = { categoryExpanded = false }) {
                categories.forEach { category ->
                    val count = categoryTaskTemplates.count { it.categoryId == category.id }
                    DropdownMenuItem(
                        text = { Text("${category.name}（$count 个任务）") },
                        onClick = { onCategorySelected(category.id); categoryExpanded = false }
                    )
                }
            }
        }
        if (selectedCategory != null) {
            Spacer(Modifier.height(4.dp))
            if (categoryTemplates.isEmpty()) {
                Text("该分类尚未配置任务", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("选择要创建的任务（已选 ${selectedPackageTemplateIds.count { it in categoryTemplateIds }}/${categoryTemplates.size}）",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    categoryTemplates.forEach { template ->
                        val checked = template.id in selectedPackageTemplateIds
                        Row(
                            modifier = Modifier.toggleable(value = checked, role = Role.Checkbox,
                                onValueChange = { onPackageTemplateChecked(template.id, it) }),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Text(template.title, fontSize = 14.sp)
                        }
                    }
                }
                if (selectedPackageTemplateIds.none { it in categoryTemplateIds }) {
                    Text("请至少选择一个任务", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("或", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        ExposedDropdownMenuBox(expanded = templateExpanded, onExpandedChange = { templateExpanded = !templateExpanded }) {
            OutlinedTextField(
                value = selectedTemplate?.title ?: "选择单个任务（展示为“其他”）",
                onValueChange = {}, readOnly = true, label = { Text("单个任务") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(templateExpanded) },
                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = templates.isNotEmpty()).fillMaxWidth(),
                enabled = templates.isNotEmpty()
            )
            ExposedDropdownMenu(expanded = templateExpanded, onDismissRequest = { templateExpanded = false }) {
                templates.forEach { template ->
                    DropdownMenuItem(
                        text = { Text("${template.title} · ⭐${template.rewardPoints}") },
                        onClick = { onTemplateSelected(template.id); templateExpanded = false }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChildSelector(
    children: List<ChildUserInfo>,
    selectedChildId: String,
    onChildSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedChild = children.find { it.uid == selectedChildId }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded }
    ) {
        OutlinedTextField(
            value = selectedChild?.name ?: "请选择孩子",
            onValueChange = {},
            readOnly = true,
            label = { Text("分配给") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = children.isNotEmpty())
                .fillMaxWidth(),
            enabled = children.isNotEmpty()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            children.forEach { child ->
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("👦")
                            Spacer(Modifier.width(8.dp))
                            Text(child.name, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Text("⭐${child.totalPoints}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    onClick = { onChildSelected(child.uid); expanded = false }
                )
            }
        }
    }
}

@Composable
private fun DateField(label: String, dateStr: String, onClick: () -> Unit) {
    val displayDate = try {
        LocalDate.parse(dateStr).format(DateTimeFormatter.ofPattern("yyyy年MM月dd日"))
    } catch (_: Exception) { dateStr }

    OutlinedTextField(
        value = displayDate,
        onValueChange = {},
        readOnly = true,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        trailingIcon = {
            IconButton(onClick = onClick) { Text("📅", fontSize = 20.sp) }
        }
    )
}
