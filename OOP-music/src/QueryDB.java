import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.List;

public class QueryDB {
    public static void main(String[] args) {
        try (Connection conn = com.database.DatabaseConnection.getConnection()) {
            if (conn != null) {
                try (Statement stmt = conn.createStatement()) {
                    ResultSet rs = stmt.executeQuery("SELECT user_id, song_id FROM user_liked_songs");
                    ResultSetMetaData rsmd = rs.getMetaData();
                    int columnCount = rsmd.getColumnCount();
                    
                    List<String> columns = new ArrayList<>();
                    for (int i = 1; i <= columnCount; i++) {
                        columns.add(rsmd.getColumnName(i).toLowerCase());
                    }
                    
                    boolean hasRecords = false;
                    while (rs.next()) {
                        hasRecords = true;
                        StringBuilder sb = new StringBuilder();
                        
                        if (columns.contains("user_id")) sb.append("user_id: ").append(rs.getString("user_id")).append("\n");
                        if (columns.contains("song_id")) sb.append("song_id: ").append(rs.getString("song_id")).append("\n");
                        
                        System.out.println(sb.toString() + "------------------------");
                    }
                    if (!hasRecords) System.out.println("Không có dữ liệu trong bảng user_liked_songs.");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
