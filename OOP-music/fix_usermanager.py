import os

path = r'D:\MUSEEK+\OOP-music\src\com\users\UserManager.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

# Fix findUser
search1 = '''        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query)) {'''
replace1 = '''        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return null;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {'''
            
catch_str1 = '''        } catch (SQLException e) {'''
catch_rep1 = '''            }
        } catch (SQLException e) {'''

# Since there are two identical search strings, we will replace them one by one.
# First one is in findUser, second is in register.

if search1 in content:
    # We will just replace all occurrences of search1 with replace1
    content = content.replace(search1, replace1)
    
    # But wait, now there are 2 extra open braces, so we need to add 2 closing braces before the catch blocks.
    # We can do this by splitting the content by the replace string and then finding the nearest catch.
    # However, it's safer to just replace specific blocks.
    
    # We can do a simple regex or find/replace for the exact catch blocks.
    # In findUser, the catch block prints "? Lỗi khi tìm user: ".
    
    catch_find_search = '''        } catch (SQLException e) {
            System.err.println("? Lỗi khi tìm user: " + e.getMessage());'''
    catch_find_replace = '''            }
        } catch (SQLException e) {
            System.err.println("? Lỗi khi tìm user: " + e.getMessage());'''
            
    content = content.replace(catch_find_search, catch_find_replace)
    
    # In register, the catch block prints "? Lỗi khi đăng ký user: ".
    catch_reg_search = '''        } catch (SQLException e) {
            System.err.println("? Lỗi khi đăng ký user: " + e.getMessage());'''
    catch_reg_replace = '''            }
        } catch (SQLException e) {
            System.err.println("? Lỗi khi đăng ký user: " + e.getMessage());'''
            
    content = content.replace(catch_reg_search, catch_reg_replace)
    
    # Wait, the return type for register is boolean, so returning `null` is a compile error!
    # I need to change `if (conn == null) return null;` in register to `if (conn == null) return false;`.
    
    # Let's fix that. In register, the query is "INSERT INTO Users..."
    # We can just string replace the specific one.
    
    register_part = '''String query = "INSERT INTO Users (id, username, password_hash) VALUES (?, LOWER(?), ?)";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return null;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {'''
            
    register_fixed = '''String query = "INSERT INTO Users (id, username, password_hash) VALUES (?, LOWER(?), ?)";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {'''
            
    content = content.replace(register_part, register_fixed)

with open(path, 'w', encoding='utf-8') as f:
    f.write(content)
