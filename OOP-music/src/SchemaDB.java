import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;

public class SchemaDB {
    public static void main(String[] args) {
        try (Connection conn = com.database.DatabaseConnection.getConnection()) {
            if (conn != null) {
                DatabaseMetaData meta = conn.getMetaData();
                String tableName = "playlists";
                
                System.out.println("--- SCHEMA OF TABLE: " + tableName + " ---");
                
                // Cột và kiểu dữ liệu
                System.out.println("\n[COLUMNS]");
                ResultSet columns = meta.getColumns(null, null, tableName, null);
                while (columns.next()) {
                    String colName = columns.getString("COLUMN_NAME");
                    String typeName = columns.getString("TYPE_NAME");
                    int colSize = columns.getInt("COLUMN_SIZE");
                    System.out.println("- " + colName + " : " + typeName + "(" + colSize + ")");
                }
                
                // Khóa chính (Primary Key)
                System.out.println("\n[PRIMARY KEY]");
                ResultSet pks = meta.getPrimaryKeys(null, null, tableName);
                while (pks.next()) {
                    String pkName = pks.getString("PK_NAME");
                    String colName = pks.getString("COLUMN_NAME");
                    System.out.println("- Column: " + colName + " (Constraint: " + pkName + ")");
                }
                
                // Khóa ngoại (Foreign Key)
                System.out.println("\n[FOREIGN KEYS]");
                ResultSet fks = meta.getImportedKeys(null, null, tableName);
                while (fks.next()) {
                    String fkName = fks.getString("FK_NAME");
                    String fkColumnName = fks.getString("FKCOLUMN_NAME");
                    String pkTableName = fks.getString("PKTABLE_NAME");
                    String pkColumnName = fks.getString("PKCOLUMN_NAME");
                    System.out.println("- Column: " + fkColumnName + " references " + pkTableName + "(" + pkColumnName + ") (Constraint: " + fkName + ")");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
