# `:family-video-app`：柠檬视频

## 职责

面向家庭儿童的私有动画媒体库 Android App。复用家长端 Supabase 邮箱密码会话（同家庭不区分家长/孩子权限），手工维护顶层剧集/电影及显式子剧集并绑定 123 云盘目录，由手机端 Media3 ExoPlayer 直连临时播放地址。

## 源码入口

| 目标 | 入口文件（`family-video-app/src/main/java/com/lemonkids/familyvideo/`） |
| --- | --- |
| 应用与入口 Activity | `FamilyVideoApp.kt`、`MainActivity.kt` |
| 登录与路由 | `feature/auth/VideoLoginScreen.kt`、`navigation/FamilyVideoNavGraph.kt` |
| 媒体库与云盘仓库 | `data/FamilyVideoRepository.kt`（`SupabaseFamilyVideoRepository`、`SupabaseEdgeCloudDriveProvider`） |
| 首页 / 详情 / 播放器 / 我的 | `feature/home/`、`feature/library/`、`feature/player/`、`feature/profile/MediaLibraryManageScreen.kt` |
| 依赖注入 | `di/FamilyVideoModule.kt` |

## 数据表与云盘边界

- **前置 SQL**（按序执行）：`20260906_family_video_library.sql` → `20260906_family_video_all_family_access.sql` → `20260919_family_video_explicit_library.sql` → `20260921_family_video_drive_token_cache.sql`。
- **数据表**：`video_drive_connections`、`video_categories`、`video_collections`（含 `parent_id`、`media_type`、`drive_folder_path`）、`video_media`（`(collection_id, drive_file_id)` 唯一）、`video_playback_records`、`video_sync_logs`、`video_drive_token_cache`（仅 `service_role` 可读写的短期 123 token 缓存）。
- **云盘边界**：
  - 123 云盘凭证仅存于 Edge Function Secrets（见 [cloud-and-ops.md](../cloud-and-ops.md)），临时播放 URL 绝不落库；仅同步绑定目录直接视频，不递归发现、创建或移动/删除云盘文件。
  - 目录页在 Edge 缓存 `5min`、Android 缓存 `24h`；封面定位仅读取直接子项中 `folder.png`/`folder.jpg`/`folder.jpeg`（换目录/手传时取消旧请求防串图）并上传至家庭隔离的 `video-covers` bucket；播放首次报错自动重签一次临时 URL。
  - 服务端预算：`connect`/`browse`/`folder_cover`/`playback_url` 服务端 `85s`（客户端 `95s`），`sync_collection` 服务端 `55s`（客户端 `65s`，超时保留上次成功视频）。

## 验证命令

```bash
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :family-video-app:assembleDebug
```
