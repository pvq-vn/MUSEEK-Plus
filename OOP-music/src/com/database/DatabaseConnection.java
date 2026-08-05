package com.database;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class DatabaseConnection {
    private static final String URL = "jdbc:postgresql://localhost:5432/museek_db";
    private static final String USER = "postgres";
    private static final String PASSWORD = "268606"; // Placeholder

    private static Connection connection = null;

    private DatabaseConnection() {}

    public static Connection getConnection() {
        try {
            if (connection == null || connection.isClosed()) {
                connection = DriverManager.getConnection(URL, USER, PASSWORD);
                System.out.println("? Kết nối PostgreSQL thành công!");
            }
        } catch (SQLException e) {
            System.err.println("? Lỗi kết nối PostgreSQL: " + e.getMessage());
        }
        return connection;
    }
}
