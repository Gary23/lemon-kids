# `:shared`：跨端领域与基础设施

> `parent-app`、`kid-task-app`、`kid-reward-app`、`kid-monitor-app`、`kid-literacy-app` 的共同依赖。完整 Model/Repository 映射见 [data-and-sql.md](../data-and-sql.md)。

## 源码入口

| 层级 | 目录 / 入口（`shared/src/main/java/com/lemonkids/shared/`） | 说明 |
| --- | --- | --- |
| 领域模型 | `model/*.kt` | 全端共享字段契约，改动需同步核对 SQL 与各端页面 |
| 仓库接口与实现 | `repository/*Repository.kt`、`repository/impl/Supabase*Repository.kt` | 应用层唯一数据接口，禁止在 App 层直连 Supabase |
| DI 与环境配置 | `di/SharedRepositoryModule.kt`、`di/SupabaseModule.kt`、`di/SupabaseEnvironment.kt` | 新增 Repository 须在此绑定；控制 `-PlocalSupabase=true` 开关 |
| 认证与会话守护 | `ui/auth/AuthViewModel.kt`、`BindingCodeScreen.kt`、`auth/ChildBindingStore.kt`、`auth/SessionRecoveryCoordinator.kt`、`auth/TaskSessionGuard.kt`、`auth/RewardSessionGuard.kt` | 按完整包名精确隔离本地绑定与会话恢复 |

## 工程红线

1. **原子事务**：任务完成/撤销、奖励兑换/使用/退星/软删除、家长调星、任务排序、番茄完成均走受控 RPC，禁止在客户端直接改表增减积分或伪造状态。
2. **Kotlinx Serialization 约束**：更新载荷与 RPC 参数必须使用显式 `JsonObject` 或强类型 DTO，严禁传递含 `List<Int>` 或混合类型的 `Map<String, Any?>`；普通任务更新（`toUpdatePayload`）不得包含 `sort_order`、`description` 或覆盖不同实例的 `due_date`。
3. **错误处理与协程取消**：Repository 必须显式向上传播 `CancellationException`，读取失败绝不静默吞错或伪装成 `0`；超时或未知响应绝不盲目重放写操作。
4. **会话与环境隔离**：`ChildBindingStore` 按完整包名精确区分线上与 `.local`（`kidtask` 与 `kidreward` 各自独立偏好）；切换本地服务器必须清理旧会话与绑定缓存，禁止在仓库提交 `service_role` 密钥。
5. **存储对象保护**：`RewardRepository.deleteRewardImage` 清理图片前必须先查 `can_delete_reward_image` RPC，保护仍被 `reward_redemptions.image_path_snapshot` 引用的对象。

## 验证命令

```bash
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :shared:testDebugUnitTest :shared:assembleDebug
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :parent-app:assembleDebug :kid-task-app:assembleDebug :kid-reward-app:assembleDebug :kid-monitor-app:assembleDebug
```
