import os

path = r'D:\MUSEEK+\OOP-music\src\com\MainController.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

# 1. Fix userLogout
logout_orig = '''    public void userLogout() {
        UserManager.getInstance().logout();
        this.currentUser = null;
        if (playlistListView != null) {
            playlistListView.getItems().removeIf(p -> !p.getCreator().equals("Hệ thống"));
        }
        this.historyManager = new History();
        showUserScreen();
        System.out.println("👋 Đã đăng xuất và dọn dẹp sạch sẽ!");
    }'''

logout_new = '''    public void userLogout() {
        UserManager.getInstance().logout();
        this.currentUser = null;
        if (playlistListView != null) {
            playlistListView.getItems().clear();
        }
        if (player != null) player.stop();
        setToggleState(likeBtn, onLikeBtn, false);
        setToggleState(queueLikeBtn, onQueueLikeBtn, false);
        this.historyManager = new History();
        hienThiManHinhHome();
        showUserScreen();
        System.out.println("👋 Đã đăng xuất và dọn dẹp sạch sẽ!");
    }'''
content = content.replace(logout_orig, logout_new)

# 2. Fix History Persistence
history_orig = '''            historyManager.addSong(s);
            if (currentUser != null) {}'''
history_new = '''            historyManager.addSong(s);
            if (currentUser != null) {
                com.users.HistoryRepository.recordPlay(currentUser.getId(), s);
            }'''
content = content.replace(history_orig, history_new)

# 3. Fix Song Like (handleLike)
like_orig1 = '''        if (favPlaylist == null) {							// Nếu chưa có => Tạo mới
            favPlaylist = new Playlist("Favorites");
            favPlaylist.setCreator(user.getUsername());
            favPlaylist.setDescription("Bài hát đã thả tim");
            user.getPlayLists().add(favPlaylist);
//             UserManager.getInstance().saveToJSON();
        }'''
like_new1 = '''        if (favPlaylist == null) {							// Nếu chưa có => Tạo mới
            favPlaylist = new Playlist("Favorites");
            favPlaylist.setId(java.util.UUID.randomUUID().toString());
            favPlaylist.setCreatorId(user.getId());
            favPlaylist.setCreator(user.getUsername());
            favPlaylist.setDescription("Bài hát đã thả tim");
            user.getPlayLists().add(favPlaylist);
            com.users.PlaylistLibrary.getInstance().addPlaylist(favPlaylist);
        }'''
content = content.replace(like_orig1, like_new1)

like_orig2 = '''        if (!isLiked) {
            favPlaylist.addSong(currentSong);
            System.out.println("❤️ Đã thích: " + currentSong.getTitle());
        } else {
            favPlaylist.removeSong(currentSong);
            System.out.println("💔 Đã bỏ thích: " + currentSong.getTitle());
        }
//         UserManager.getInstance().saveToJSON();			// Lưu lại'''
like_new2 = '''        if (!isLiked) {
            favPlaylist.addSong(currentSong);
            com.users.PlaylistLibrary.getInstance().addSongToPlaylist(favPlaylist.getId(), currentSong.getSongID());
            System.out.println("❤️ Đã thích: " + currentSong.getTitle());
        } else {
            favPlaylist.removeSong(currentSong);
            com.users.PlaylistLibrary.getInstance().removeSongFromPlaylist(favPlaylist.getId(), currentSong.getSongID());
            System.out.println("💔 Đã bỏ thích: " + currentSong.getTitle());
        }'''
content = content.replace(like_orig2, like_new2)

# 4. Fix Playlist Like (toggleLikePlaylist)
plike_orig = '''        if (!isLiked) {
            likedList.add(currentPl);
            System.out.println("❤️ Đã thích playlist: " + currentPl.getTitle());
        } else {
            System.out.println("💔 Đã bỏ thích playlist: " + currentPl.getTitle());
        }
//         UserManager.getInstance().saveToJSON();'''
plike_new = '''        if (!isLiked) {
            likedList.add(currentPl);
            com.users.PlaylistLibrary.getInstance().setLiked(currentUser.getId(), currentPl, true);
            System.out.println("❤️ Đã thích playlist: " + currentPl.getTitle());
        } else {
            com.users.PlaylistLibrary.getInstance().setLiked(currentUser.getId(), currentPl, false);
            System.out.println("💔 Đã bỏ thích playlist: " + currentPl.getTitle());
        }'''
content = content.replace(plike_orig, plike_new)

# 5. Fix Custom Playlist Mutations
context_add_orig = '''                target.addSong(currentSong);
                saveAllChanges();'''
context_add_new = '''                target.addSong(currentSong);
                com.users.PlaylistLibrary.getInstance().addSongToPlaylist(target.getId(), currentSong.getSongID());'''
content = content.replace(context_add_orig, context_add_new)

context_rem_orig = '''                target.removeSong(currentSong);
                saveAllChanges();'''
context_rem_new = '''                target.removeSong(currentSong);
                com.users.PlaylistLibrary.getInstance().removeSongFromPlaylist(target.getId(), currentSong.getSongID());'''
content = content.replace(context_rem_orig, context_rem_new)

# 6. Fix Playlist Creation logic
create_orig = '''                if (currentUser != null) {
                    newPlaylist.setCreator(currentUser.getUsername());
                    playlistLibrary.addPlaylist(newPlaylist);					// Lưu vào JSON sau khi tạo mới
                    currentUser.getPlayLists().add(newPlaylist);
//                     UserManager.getInstance().saveToJSON();
                }'''
create_new = '''                if (currentUser != null) {
                    newPlaylist.setCreator(currentUser.getUsername());
                    newPlaylist.setCreatorId(currentUser.getId());
                    if (newPlaylist.getId() == null) newPlaylist.setId(java.util.UUID.randomUUID().toString());
                    playlistLibrary.addPlaylist(newPlaylist);
                    currentUser.getPlayLists().add(newPlaylist);
                }'''
content = content.replace(create_orig, create_new)

# There is another place in handleUpload where it creates a playlist "Nhạc tải lên" (Uploads)
upload_orig = '''        if (uploadPlaylist == null) {
            uploadPlaylist = new Playlist("Nhạc tải lên");
            uploadPlaylist.setCreator(currentUser.getUsername());
            uploadPlaylist.setDescription("Nhạc bạn đã tải lên hệ thống");
            currentUser.getPlayLists().add(uploadPlaylist);
//             UserManager.getInstance().saveToJSON();
            playlistLibrary.addPlaylist(uploadPlaylist);
        }'''
upload_new = '''        if (uploadPlaylist == null) {
            uploadPlaylist = new Playlist("Nhạc tải lên");
            uploadPlaylist.setId(java.util.UUID.randomUUID().toString());
            uploadPlaylist.setCreatorId(currentUser.getId());
            uploadPlaylist.setCreator(currentUser.getUsername());
            uploadPlaylist.setDescription("Nhạc bạn đã tải lên hệ thống");
            currentUser.getPlayLists().add(uploadPlaylist);
            playlistLibrary.addPlaylist(uploadPlaylist);
        }'''
content = content.replace(upload_orig, upload_new)

upload_song_orig = '''        if (!uploadPlaylist.getSongs().contains(song)) {
            uploadPlaylist.addSong(song);
//             UserManager.getInstance().saveToJSON();
//             playlistLibrary.saveToJSON();
        }'''
upload_song_new = '''        if (!uploadPlaylist.getSongs().contains(song)) {
            uploadPlaylist.addSong(song);
            com.users.PlaylistLibrary.getInstance().addSongToPlaylist(uploadPlaylist.getId(), song.getSongID());
        }'''
content = content.replace(upload_song_orig, upload_song_new)

with open(path, 'w', encoding='utf-8') as f:
    f.write(content)
print("MainController.java updated.")
