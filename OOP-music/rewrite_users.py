import os

db_conn_path = r'D:\MUSEEK+\OOP-music\src\com\database\DatabaseConnection.java'
user_mgr_path = r'D:\MUSEEK+\OOP-music\src\com\users\UserManager.java'

db_conn_content = '''package com.database;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class DatabaseConnection {
    private static final String URL = "jdbc:postgresql://localhost:5432/museek_db";
    private static final String USER = "postgres";
    private static final String PASSWORD = "password"; // Placeholder

    private static Connection connection = null;

    private DatabaseConnection() {}

    public static Connection getConnection() {
        try {
            if (connection == null || connection.isClosed()) {
                connection = DriverManager.getConnection(URL, USER, PASSWORD);
                System.out.println("? K\u1ebft n\u1ed1i PostgreSQL th\u00e0nh c\u00f4ng!");
            }
        } catch (SQLException e) {
            System.err.println("? L\u1ed7i k\u1ebft n\u1ed1i PostgreSQL: " + e.getMessage());
        }
        return connection;
    }
}
'''

with open(db_conn_path, 'w', encoding='utf-8') as f:
    f.write(db_conn_content)

user_mgr_content = '''package com.users;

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
        // No longer loading from JSON. Data is handled via PostgreSQL.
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

        String query = "SELECT user_id, username, password_hash FROM Users WHERE username = LOWER(?)";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query)) {

            pstmt.setString(1, username);
            ResultSet rs = pstmt.executeQuery();

            if (rs.next()) {
                User user = new User();
                user.setId(rs.getString("user_id"));
                user.setUsername(rs.getString("username"));
                user.setPasswordHash(rs.getString("password_hash"));
                return user;
            }
        } catch (SQLException e) {
            System.err.println("? L\u1ed7i t\u00ecm ki\u1ebfm user: " + e.getMessage());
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

        String query = "INSERT INTO Users (user_id, username, password_hash) VALUES (?, LOWER(?), ?)";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query)) {

            pstmt.setString(1, newUserId);
            pstmt.setString(2, username);
            pstmt.setString(3, hashedPassword);

            int rowsAffected = pstmt.executeUpdate();
            if (rowsAffected > 0) {
                System.out.println("? \u0110\u0103ng k\u00fd th\u00e0nh c\u00f4ng: " + username);
                return true;
            }
        } catch (SQLException e) {
            System.err.println("? L\u1ed7i \u0110\u0103ng k\u00fd user: " + e.getMessage());
        }
        return false;
    }

    public User login(String username, String password) {
        if (username == null || password == null) return null;

        User user = findUser(username);
        if (user == null) {
            System.out.println("? User kh\u00f4ng t\u1ed3n t\u1ea1i: " + username);
            return null;
        }

        String inputHash = User.hashPassword(password);
        if (user.getPasswordHash().equals(inputHash)) {
            this.currentUser = user;
            System.out.println("? \u0110\u0103ng nh\u1eadp th\u00e0nh c\u00f4ng: " + username);
            return user;
        }

        System.out.println("? Sai m\u1eadt kh\u1ea9u!");
        return null;
    }
}
'''

with open(user_mgr_path, 'w', encoding='utf-8') as f:
    f.write(user_mgr_content)
    
print("Data layer phase 1 files generated safely in UTF-8 without BOM.")
