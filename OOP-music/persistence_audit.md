# Báo Cáo Audit User Data Persistence (MUSEEK+)

Dưới đây là kết quả kiểm tra chuyên sâu toàn bộ hệ thống lưu trữ và đồng bộ dữ liệu của MUSEEK+ dựa trên source code hiện tại (Không can thiệp, không sửa code).

---

## 1. Danh sách tất cả class liên quan

- `UserManager` (Quản lý User, Login, Logout, load data)
- `User` (Model Cache trên RAM của user)
- `MainController` (Điều phối UI và đồng bộ cache RAM)
- `UserProfileController` (Controller của tab Settings/Profile)
- `LibraryController` (Sidebar UI điều hướng)
- `HistoryRepository` (Thao tác DB: Bảng User_History)
- `PlaylistLibrary` (Thao tác DB: Bảng Playlists, Playlist_Songs, User_Liked_Playlists, user_liked_songs)
- `History` (Model RAM cache quản lý lịch sử nghe nhạc)
- `SongLibrary` (Tương tác với kho bài hát hệ thống)
- `Playlist` (Model đại diện danh sách bài hát)
- `DatabaseConnection` (Quản lý kết nối JDBC)

---

## 2. Đường dẫn file, chức năng và methods

- **`src/com/users/UserManager.java`**
  - Chức năng: Đăng nhập, đăng xuất, khởi tạo dữ liệu cache khi login.
  - Methods: `login()`, `loadAccountData()`, `register()`.
- **`src/com/users/User.java`**
  - Chức năng: Lưu trữ dữ liệu phiên (RAM) của user hiện tại.
  - Methods: `getPlayLists()`, `getLikedPlaylists()`, `getHistory()`.
- **`src/com/users/HistoryRepository.java`**
  - Chức năng: Đọc và Ghi lịch sử nghe xuống PostgreSQL.
  - Methods: `loadPlayedSongs()`, `recordPlay()`.
- **`src/com/users/PlaylistLibrary.java`**
  - Chức năng: Đọc và Ghi các thao tác về Playlist và Like xuống DB.
  - Methods: `addPlaylist()`, `loadForUser()`, `toggleLikeSong()`, `setLiked()`.
- **`src/com/MainController.java`**
  - Chức năng: Cập nhật UI, kích hoạt lưu RAM và gọi repo lưu DB khi người dùng tương tác (như bấm Like, tạo playlist, next bài).
  - Methods: `caiDatBackend()`, `setLoggedInUser()`, `handleLike()`, `userLogout()`, `hienThiManHinhHome()`, `chuanBiGiaoDienLibrary()`.
- **`src/com/users/History.java`**
  - Chức năng: Quản lý biến RAM cache lịch sử `LinkedList<SongRecord>`.
  - Methods: `addSong()`, `getPlayedSongs()`.
- **`src/com/users/UserProfileController.java`**
  - Chức năng: Render màn hình Settings/Profile, hiển thị lịch sử ở Settings.
  - Methods: `hienThiThongTin()`.

---

## 3. Mô tả luồng hoạt động

**Luồng Login:**
Login (`UserManager.login`)
↓
Query Database xác thực User
↓
Gán dữ liệu vào đối tượng `CurrentUser`
↓
Gọi `UserManager.loadAccountData()`
↓
Load Playlist (`PlaylistLibrary.loadForUser`)
↓
Load Liked Playlist (`PlaylistLibrary.loadLikedForUser`)
↓
Load History (`HistoryRepository.loadPlayedSongs`)
↓
**[THIẾU SÓT LỚN]: Không hề có bước Load Favorite (user_liked_songs). Hệ thống bỏ quên hoàn toàn việc query bài hát yêu thích.**
↓
Truyền qua `MainController.setLoggedInUser()`
↓
Gán `historyManager` trên RAM
↓
Gọi `caiDatBackend()` và `hienThiManHinhHome()` (Update UI)

---

## 4. Nơi gọi câu lệnh SQL 

- **Favorites (`user_liked_songs`)**:
  - `INSERT INTO`: `PlaylistLibrary.toggleLikeSong` (dùng `ON CONFLICT DO NOTHING`).
  - `DELETE`: `PlaylistLibrary.toggleLikeSong`.
  - `UPDATE`: Không.
  - `SELECT`: **KHÔNG CÓ**. (Đây là lý do tại sao login xong là trống trơn).
- **Playlist (`Playlists`)**:
  - `INSERT INTO`: `PlaylistLibrary.addPlaylist`.
  - `UPDATE`: `PlaylistLibrary.updatePlaylist`.
  - `DELETE`: `PlaylistLibrary.deletePlaylist`.
  - `SELECT`: `PlaylistLibrary.loadForUser`, `PlaylistLibrary.getAllPlaylists`.
- **PlaylistSongs (`Playlist_Songs`)**:
  - `INSERT INTO`: `PlaylistLibrary.addSongToPlaylist`.
  - `UPDATE`: Không.
  - `DELETE`: `PlaylistLibrary.removeSongFromPlaylist`.
  - `SELECT`: Truy vấn lồng bên trong `loadForUser` và `getAllPlaylists`.
- **ListeningHistory (`User_History`)**:
  - `INSERT INTO`: `HistoryRepository.recordPlay`.
  - `UPDATE`: Không.
  - `DELETE`: `HistoryRepository.recordPlay`.
  - `SELECT`: `HistoryRepository.loadPlayedSongs`.
- **Users (`Users`)**:
  - `INSERT INTO`: `UserManager.register`.
  - `UPDATE`: `UserManager.updateProfile`.
  - `DELETE`: Không.
  - `SELECT`: `UserManager.findUser`, `UserManager.login`.

---

## 5. Trạng thái lưu trữ dữ liệu

- **Favorite có đang lưu xuống Database hay chỉ ObservableList?**
  - Khi thả tim: **CÓ** lưu xuống Database qua hàm `toggleLikeSong`.
  - Khi login: **CHỈ LƯU TRÊN RAM** (Playlist có tên "Favorites" sinh ra ngẫu nhiên trong `handleLike` mà không bao giờ được phục hồi từ DB).
- **Playlist có đang lưu Database hay chỉ RAM?**
  - Đang lưu cả 2, NHƯNG khi nạp từ DB lên RAM gặp lỗi nghiêm trọng (Câu lệnh `INSERT` dùng cột `user_id`, nhưng câu lệnh `SELECT` lúc login lại query bằng cột `creator_id`). Sai lệch Schema này khiến việc load playlist từ DB âm thầm thất bại và ném Exception.
- **History có đang INSERT mỗi lần nghe không?**
  - **CÓ**. Gọi thông qua `HistoryRepository.recordPlay`.
- **History có UPDATE last_played không?**
  - **KHÔNG**. Hệ thống dùng cách `DELETE` bản ghi cũ của bài đó đi, rồi `INSERT INTO` một bản ghi mới với `CURRENT_TIMESTAMP` để đưa nó lên đầu danh sách.
- **Có dùng UPSERT không?**
  - **KHÔNG** dùng UPSERT cho History. Có dùng `INSERT ... ON CONFLICT DO NOTHING` cho Favorites (Liked Songs và Liked Playlists).

---

## 6. Sử dụng RAM Cache

Các cấu trúc dữ liệu lưu cache user bao gồm:
- **`List<Playlist>`** (`ArrayList`)
  - *Biến:* `user.playLists` và `user.likedPlaylists` (trong `User.java`).
  - *Dữ liệu:* Cache toàn bộ cấu trúc các playlist cá nhân. 
- **`List<Song>`** (`ArrayList`)
  - *Biến:* `Playlist.songs` (trong `Playlist.java`).
  - *Dữ liệu:* Cache các bài hát bên trong một Playlist hoặc Favorite.
- **`LinkedList<SongRecord>`**
  - *Biến:* `History.userHistory` (trong `History.java`).
  - *Dữ liệu:* Cache chuỗi các bài hát đã nghe. *Ghi chú:* Gây lỗi trùng lặp do chỉ dùng `.addLast()` mà không quét trùng.
- **`Set<String>`** (`HashSet`)
  - *Biến:* `Playlist.likedByUsers`.
  - *Dữ liệu:* Cache đếm số lượng người thả tim playlist (RAM-based).
- **`Map<String, Integer>`** (`HashMap`)
  - *Biến:* `History.userPlayCount`.
  - *Dữ liệu:* Thống kê số lần nghe nội bộ.

---

## 7. Kiểm tra Home History

- **Nguồn:** RAM Cache (`currentUser.getHistory().getPlayedSongs()`).
- **Cách hoạt động:** Giao diện Home được render lại khi Login. Lúc này, RAM Cache được lấp đầy từ lệnh lấy dữ liệu DB (`HistoryRepository.loadPlayedSongs`). Vì DB đã áp dụng chiến thuật `DELETE + INSERT`, dữ liệu trong DB không bị trùng lặp. Kết quả là UI Home nhận được một mảng sạch, đúng thứ tự và không trùng.

---

## 8. Kiểm tra Settings History

- **Nguồn:** RAM Cache (`user.getHistory().getPlayedSongs()`).
- **Nguồn giống Home không?** **GIỐNG HỆT** (Cùng 1 con trỏ bộ nhớ).
- **Vì sao Settings sai?** Khi user bắt đầu nghe nhạc, hàm `MainController` sẽ ném bài đó vào RAM Cache thông qua `history.addSong(song)`. Hàm `addSong` của cấu trúc `LinkedList` được lập trình cứng là `.addLast()`. Nó đẩy liên tục bài mới vào mà không hề tìm và xóa bản ghi cũ của bài đó (Không có tính năng khử trùng lặp trên RAM). Dẫn đến RAM Cache phình to: A B C A. Home chỉ đúng nếu user chưa nghe gì nhiều trong phiên làm việc. Khi mở Settings, code render toàn bộ mảng A B C A ra giao diện.

---

## 9. Quá trình Logout/Login

- **Logout có clear cache gì?**
  - **CÓ**. Hàm `MainController.userLogout()` thiết lập lại hoàn toàn đối tượng: gán `currentUser = null`, `this.historyManager = new History()` (clear sạch LinkedList), và dọn UI biến `libraryView = null`. Cache được xóa rất triệt để.
- **Login có reload lại Favorite không?**
  - **KHÔNG**. Không tồn tại lệnh query `SELECT` nào cho Favorite.
- **Login có reload Playlist không?**
  - **CÓ**, nhưng Query Database sai tên cột (`creator_id` thay vì `user_id`) khiến tiến trình này trả về một mảng rỗng (Exception bị nuốt mất).
- **Login có reload History không?**
  - **CÓ**. Chạy rất tốt bằng hàm `HistoryRepository.loadPlayedSongs` lấy từ PostgresQL.

---

## 10. Kết luận 

Toàn bộ các lỗi mà bạn miêu tả xuất phát từ 3 điểm đứt gãy sau (Tôi không sửa, chỉ báo cáo):

1. **Bug mất Favorite:** Data lưu xuống DB thành công, nhưng tiến trình khởi tạo Account (Login) đã bị code bỏ quên, không hề có lệnh query `SELECT` từ bảng `user_liked_songs` để dựng lại Playlist tên "Favorites".
2. **Bug mất Playlist:** Có code load từ DB (`loadForUser`), nhưng dev viết nhầm tên cột trong câu SQL: Hàm Insert dùng `user_id` nhưng hàm Select tìm `creator_id`. Kết quả là query fail, văng mảng rỗng.
3. **Bug History trùng lặp trong Settings:** Database không trùng, nhưng bản copy trên RAM Cache (`LinkedList userHistory`) chỉ liên tục đẩy vào `.addLast()` mỗi lần sang bài mới mà không có vòng lặp để xóa lịch sử cũ của bài đó.

Audit hoàn tất! Hệ thống cần can thiệp logic ở 3 class: `UserManager.java` (gọi thêm Fav DB), `PlaylistLibrary.java` (sửa query cột Playlist), và `History.java` (Khử trùng lặp `LinkedList`).
