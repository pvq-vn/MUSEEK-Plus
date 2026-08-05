import os

path = r'D:\MUSEEK+\OOP-music\src\com\MainController.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

# Fix handleLike
like_old = '''        if (!isLiked) {
            favPlaylist.addSong(currentSong);
            com.users.PlaylistLibrary.getInstance().addSongToPlaylist(favPlaylist.getId(), currentSong.getSongID());
            System.out.println("❤️ Đã thích: " + currentSong.getTitle());
        } else {
            favPlaylist.removeSong(currentSong);
            com.users.PlaylistLibrary.getInstance().removeSongFromPlaylist(favPlaylist.getId(), currentSong.getSongID());
            System.out.println("💔 Đã bỏ thích: " + currentSong.getTitle());
        }
        updateLikeButtonColor();
    }'''

like_new = '''        if (!isLiked) {
            favPlaylist.addSong(currentSong);
            com.users.PlaylistLibrary.getInstance().addSongToPlaylist(favPlaylist.getId(), currentSong.getSongID());
            com.users.PlaylistLibrary.getInstance().toggleLikeSong(user.getId(), currentSong.getSongID(), true);
            System.out.println("❤️ Đã thích: " + currentSong.getTitle());
        } else {
            favPlaylist.removeSong(currentSong);
            com.users.PlaylistLibrary.getInstance().removeSongFromPlaylist(favPlaylist.getId(), currentSong.getSongID());
            com.users.PlaylistLibrary.getInstance().toggleLikeSong(user.getId(), currentSong.getSongID(), false);
            System.out.println("💔 Đã bỏ thích: " + currentSong.getTitle());
        }
        updateLikeButtonColor();
    }'''

content = content.replace(like_old, like_new)

# Fix userLogout
logout_old = '''    public void userLogout() {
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
        this.libraryView = null; // Fix Ghost UI
        hienThiManHinhHome();
        showUserScreen();
        System.out.println("👋 Đã đăng xuất và dọn dẹp sạch sẽ!");
    }'''

content = content.replace(logout_old, logout_new)


with open(path, 'w', encoding='utf-8') as f:
    f.write(content)
print("MainController patched successfully")
