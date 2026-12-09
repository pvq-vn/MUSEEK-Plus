# MUSEEK+ — Ứng dụng Nghe nhạc MVC Không Giới Hạn (Web + Android 8.0+)

**MUSEEK+** là hệ thống nghe nhạc kiến trúc **MVC (Model – View – Controller)** gồm 2 nền tảng:
1. **`server/`** — Backend Node.js + Express + SQLite + Web App Responsive (Laptop & Mobile, Dark/Light/System Mode).
2. **`android/`** — Ứng dụng Android Native (Kotlin + Jetpack Compose Material 3 + Media3 ExoPlayer `MediaSessionService`, hỗ trợ **Android 8.0 Oreo / API 26 trở lên**).

---

## Tính năng nổi bật

- **Playlist không giới hạn (> 5.000 bài hát):** Lưu trữ trong SQLite cục bộ, hỗ trợ convert toàn bộ playlist YouTube / YouTube Music bằng continuation pagination và nối nhiều playlist thành một (có tùy chọn lọc trùng).
- **Nghe nhạc không quảng cáo & Tắt màn hình (Android 8.0+):** Giải mã trực tiếp luồng âm thanh (`audio/mp4` / `audio/webm`) và chạy qua `MediaSessionService` Foreground Service với `WakeLock` + `AudioFocus` + điều khiển màn hình khóa.
- **Đồng bộ View, Watch History & Vạch đỏ 100% trên YouTube:**
  - Khi đăng nhập tài khoản YouTube (WebView tích hợp trên Android hoặc Cookie trên Web), ứng dụng gửi xác thực `SAPISIDHASH` tới `/api/stats/playback` và `/api/stats/watchtime`.
  - Khi bạn nghe đạt ngưỡng hoàn thành (mặc định **90%**, tùy chỉnh 80%–98%), hệ thống tự động chốt ping hoàn tất (`et = duration`, `cmt = duration`, `state = ended`, `final = 1`) để YouTube hiển thị **đầy vạch đỏ 100%** trong Lịch sử xem thay vì chỉ một vạch nhỏ ở đầu video.
- **Sắp xếp đa tiêu chí ngược/xuôi (9 tiêu chí):** Thứ tự gốc, Lượt nghe của bạn, Ngày thêm vào hệ thống, Ngày phát hành, Lượt xem YouTube, Tên bài hát, Nghệ sĩ, Thời lượng, Lần nghe gần nhất (tăng dần / giảm dần).
- **Smart Shuffle toàn bộ playlist ưu tiên bài ít nghe nhất:**
  - Mọi bài hát mới thêm vào hệ thống đều bắt đầu với `user_play_count = 0`.
  - Mỗi lần nghe, lượt nghe của bạn tăng thêm `+1`.
  - Thuật toán **Least-Played Tier Shuffle** (và **Weighted Shuffle**) trộn đều **100% toàn bộ playlist** (không bị giới hạn 100 bài đầu), ưu tiên nhóm `0 lượt` -> `1 lượt` -> `2 lượt`...
- **Danh sách đang phát (Queue) tách biệt với Playlist lưu trữ:** Hỗ trợ tìm kiếm trực tiếp trên YouTube/YT Music hoặc dán link YouTube, Spotify, Zing MP3, NhacCuaTui; hỗ trợ **Phát ngay**, **Thêm ngay sau bài đang phát (`+Kế`)**, **Thêm vào cuối hàng đợi (`+Cuối`)**, hoặc **Lưu vào Playlist**.
- **Giao diện Dark Mode / Light Mode / System:** Tự động theo hệ thống hoặc chuyển đổi linh hoạt trên cả Web lẫn Android.

---

## Kiến trúc MVC

### 1. Web & Backend (`server/`)
- **Models (`server/src/models/`):** `Database.js`, `TrackModel.js`, `PlaylistModel.js`, `QueueModel.js`, `HistoryModel.js`, `AccountModel.js`, plus Client `public/js/models/ApiClient.js`, `AppStateModel.js`.
- **Views (`server/src/views/index.html`, `server/public/css/style.css`, `server/public/js/views/`):** `PlaylistView.js`, `SearchView.js`, `QueueView.js`, `PlayerView.js`, `AccountsView.js`, `ThemeView.js`.
- **Controllers (`server/src/controllers/` & `public/js/controllers/`):** `PlaylistController.js`, `SearchController.js`, `QueueController.js`, `PlaybackController.js`, `StreamController.js`, `AccountController.js`, `AppController.js`.
- **Services (`server/src/services/`):** `ShuffleEngine.js`, `YouTubeService.js`, `PlaybackTrackerService.js`, `MultiPlatformImporter.js`.

### 2. Android App (`android/`)
- **Model (`com.museek.app.model`):** `Models.kt`, `ShuffleEngine.kt`, `MultiPlatformUrlParser.kt`, `MuseekDatabase.kt`.
- **View (`com.museek.app.view`):** `MuseekTheme.kt`, `MainScreen.kt`, `LibraryView.kt`, `SearchView.kt`, `QueueView.kt`, `AccountsAndSettingsView.kt`.
- **Controller (`com.museek.app.controller`):** `MuseekController.kt`.
- **Service (`com.museek.app.service`):** `MuseekPlaybackService.kt`, `YouTubeInnerTubeClient.kt`, `YouTubeHistoryTracker.kt`, `BackendSyncService.kt`.

---

## Hướng dẫn chạy & kiểm thử

### Chạy Web & Backend
```bash
cd server
npm install
npm start
# Mở trình duyệt tại http://localhost:3000
```

Chạy test backend:
```bash
cd server
npm test
```

### Build & Cài đặt Android App (Android 8.0+)
```powershell
cd android
.\gradlew.bat testDebugUnitTest assembleDebug
```
File APK xuất ra tại: `android/app/build/outputs/apk/debug/app-debug.apk`.
Bạn có thể dùng app Android hoàn toàn độc lập, hoặc nhập địa chỉ Server (`http://<IP-máy-tính>:3000`) trong mục **Tài khoản & Cài đặt** để đồng bộ hai chiều với bản Web.
