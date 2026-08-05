package com.users;

import com.database.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

public class UserManager {
    private static UserManager instance;
    private User currentUser = null;

    private UserManager() {
    }

    public static UserManager getInstance() {
        if (instance == null) instance = new UserManager();
        return instance;
    }

    public User getCurrentUser() {
        return currentUser;
    }

    public void setCurrentUser(User user) {
        this.currentUser = user;
    }

    public void logout() {
        this.currentUser = null;
    }

    public User findUser(String username) {
        if (username == null || username.trim().isEmpty()) return null;

        String query = "SELECT id, username, password_hash, name, age, email, description FROM Users WHERE username = LOWER(?)";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return null;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {

            pstmt.setString(1, username);
            ResultSet rs = pstmt.executeQuery();

            if (rs.next()) {
                User user = new User();
                user.setId(rs.getString("id"));
                user.setUsername(rs.getString("username"));
                user.setPasswordHash(rs.getString("password_hash"));
                user.setName(rs.getString("name"));
                int age = rs.getInt("age");
                user.setAge(rs.wasNull() ? null : String.valueOf(age));
                user.setEmail(rs.getString("email"));
                user.setDescription(rs.getString("description"));
                loadAccountData(user);
                return user;
            }
            }
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("? Lỗi tìm kiếm user: " + e.getMessage());
        }
        return null;
    }

    public boolean register(String username, String password) {
        if (username == null || username.trim().isEmpty()) return false;
        if (password == null || password.length() < 6) return false;

        // Check if user already exists
        if (findUser(username) != null) return false;

        String newUserId = UUID.randomUUID().toString();
        String hashedPassword = User.hashPassword(password);

        String query = "INSERT INTO Users (id, username, password_hash) VALUES (?, LOWER(?), ?)";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {

            pstmt.setString(1, newUserId);
            pstmt.setString(2, username);
            pstmt.setString(3, hashedPassword);

            int rowsAffected = pstmt.executeUpdate();
            if (rowsAffected > 0) {
                System.out.println("? Đăng ký thành công: " + username);
                return true;
            }
            }
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("? Lỗi Đăng ký user: " + e.getMessage());
        }
        return false;
    }

    public User login(String username, String password) {
        if (username == null || password == null) return null;

        User user = findUser(username);
        if (user == null) {
            System.out.println("? User không tồn tại: " + username);
            return null;
        }

        String inputHash = User.hashPassword(password);
        if (user.getPasswordHash().equals(inputHash)) {
            this.currentUser = user;
            System.out.println("? Đăng nhập thành công: " + username);
            return user;
        }

        System.out.println("? Sai mật khẩu!");
        return null;
    }

    private void loadAccountData(User user) {
        if (user == null || user.getId() == null) return;
        PlaylistLibrary playlists = PlaylistLibrary.getInstance();
        user.setPlayLists(playlists.loadForUser(user.getId()));
        
        com.musicPlayer.Playlist favorites = playlists.loadFavoritesForUser(user.getId());
        favorites.setCreator(user.getUsername());
        user.getPlayLists().add(favorites);
        user.setLikedPlaylists(playlists.loadLikedForUser(user.getId()));
        History history = new History();
        java.util.List<com.musicPlayer.Song> dbSongs = HistoryRepository.loadPlayedSongs(user.getId());
        java.util.Collections.reverse(dbSongs);
        for (com.musicPlayer.Song song : dbSongs) history.addSong(song);
        user.setHistory(history);
    }

    public boolean updateProfile(User user, String name, String age, String email, String description) {
        if (user == null || user.getId() == null) return false;
        Integer parsedAge = null;
        if (age != null && !age.trim().isEmpty()) {
            try {
                parsedAge = Integer.valueOf(age.trim());
                if (parsedAge < 0 || parsedAge > 150) return false;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        String query = "UPDATE Users SET name = ?, age = ?, email = ?, description = ? WHERE id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, emptyToNull(name));
                if (parsedAge == null) pstmt.setNull(2, java.sql.Types.INTEGER); else pstmt.setInt(2, parsedAge);
                pstmt.setString(3, emptyToNull(email));
                pstmt.setString(4, emptyToNull(description));
                pstmt.setString(5, user.getId());
                if (pstmt.executeUpdate() != 1) return false;
            }
            user.setName(emptyToNull(name));
            user.setAge(parsedAge == null ? null : String.valueOf(parsedAge));
            user.setEmail(emptyToNull(email));
            user.setDescription(emptyToNull(description));
            return true;
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("Lỗi cập nhật hồ sơ: " + e.getMessage());
            return false;
        }
    }

    private String emptyToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }
}
