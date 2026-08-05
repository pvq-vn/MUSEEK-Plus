package com.database;

import java.sql.Connection;
import java.sql.SQLException;

public class TestConnection {
    public static void main(String[] args) {
        System.out.println("Kiểm tra kết nối Database...");
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn != null && !conn.isClosed()) {
                System.out.println("? Kết nối Database hoạt động tốt!");
            } else {
                System.out.println("? Kết nối thất bại.");
            }
        } catch (SQLException e) {
            System.err.println("? Exception kết nối: " + e.getMessage());
        }
    }
}
