import os

def fix_history():
    path = r'D:\MUSEEK+\OOP-music\src\com\users\History.java'
    with open(path, 'r', encoding='utf-8') as f:
        content = f.read()

    old_code = '''    public void addSong(Song song) {
        if (song == null) return;

        // 1. Thêm vào lịch sử (List)
        SongRecord record = new SongRecord(song, LocalDate.now());
        if (userHistory.size() >= MAX_HISTORY_SIZE) {'''

    new_code = '''    public void addSong(Song song) {
        if (song == null) return;

        // Xóa trùng lặp trước khi thêm
        userHistory.removeIf(record -> record.getSong().getSongID().equals(song.getSongID()));

        // 1. Thêm vào lịch sử (List)
        SongRecord record = new SongRecord(song, LocalDate.now());
        if (userHistory.size() >= MAX_HISTORY_SIZE) {'''

    if old_code in content:
        content = content.replace(old_code, new_code)
        with open(path, 'w', encoding='utf-8') as f:
            f.write(content)
        print("Fixed History.java")

def fix_playlist_library():
    path = r'D:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java'
    with open(path, 'r', encoding='utf-8') as f:
        content = f.read()

    # Fix loadForUser query
    old_load = '''"SELECT p.id, p.name, p.creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM Playlists p JOIN Users u ON u.id = p.creator_id WHERE p.creator_id = ?"'''
    new_load = '''"SELECT p.id, p.name, p.user_id AS creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM Playlists p JOIN Users u ON u.user_id = p.user_id WHERE p.user_id = ?"'''
    content = content.replace(old_load, new_load)

    # Fix loadLikedForUser query
    old_liked = '''"SELECT p.id, p.name, p.creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM User_Liked_Playlists l JOIN Playlists p ON p.id = l.playlist_id " +
                "LEFT JOIN Users u ON u.id = p.creator_id WHERE l.user_id = ?"'''
    new_liked = '''"SELECT p.id, p.name, p.user_id AS creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM User_Liked_Playlists l JOIN Playlists p ON p.id = l.playlist_id " +
                "LEFT JOIN Users u ON u.user_id = p.user_id WHERE l.user_id = ?"'''
    content = content.replace(old_liked, new_liked)

    # Fix deletePlaylist query
    old_del = '''"DELETE FROM Playlists WHERE id = ? AND creator_id = ?"'''
    new_del = '''"DELETE FROM Playlists WHERE id = ? AND user_id = ?"'''
    content = content.replace(old_del, new_del)

    # Add loadFavoritesForUser method
    add_method = '''
    public Playlist loadFavoritesForUser(String userId) {
        Playlist favPlaylist = new Playlist("Favorites");
        favPlaylist.setDescription("Bài hát đã thả tim");
        String songQuery = "SELECT s.id, s.title, s.artist, s.album, s.duration, s.file_path, s.play_count, s.total_like " +
                "FROM Songs s JOIN user_liked_songs uls ON s.id = uls.song_id WHERE uls.user_id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return favPlaylist;
            try (PreparedStatement pstmt = conn.prepareStatement(songQuery)) {
                pstmt.setString(1, userId);
                try (ResultSet rs = pstmt.executeQuery()) {
                    while (rs.next()) {
                        favPlaylist.addSong(mapSong(rs));
                    }
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return favPlaylist;
    }
'''
    if "loadFavoritesForUser" not in content:
        content = content[:content.rindex('}')] + add_method + "}\n"

    with open(path, 'w', encoding='utf-8') as f:
        f.write(content)
    print("Fixed PlaylistLibrary.java")

def fix_user_manager():
    path = r'D:\MUSEEK+\OOP-music\src\com\users\UserManager.java'
    with open(path, 'r', encoding='utf-8') as f:
        content = f.read()

    old_acc = '''        PlaylistLibrary playlists = PlaylistLibrary.getInstance();
        user.setPlayLists(playlists.loadForUser(user.getId()));'''

    new_acc = '''        PlaylistLibrary playlists = PlaylistLibrary.getInstance();
        user.setPlayLists(playlists.loadForUser(user.getId()));
        
        Playlist favorites = playlists.loadFavoritesForUser(user.getId());
        favorites.setCreator(user.getUsername());
        user.getPlayLists().add(favorites);'''

    if old_acc in content:
        content = content.replace(old_acc, new_acc)
        with open(path, 'w', encoding='utf-8') as f:
            f.write(content)
        print("Fixed UserManager.java")

if __name__ == '__main__':
    fix_history()
    fix_playlist_library()
    fix_user_manager()
