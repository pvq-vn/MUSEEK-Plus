import re

files = [
    r'D:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java',
    r'D:\MUSEEK+\OOP-music\src\com\users\UserManager.java',
    r'D:\MUSEEK+\OOP-music\src\com\users\HistoryRepository.java'
]

for filepath in files:
    try:
        with open(filepath, 'r', encoding='utf-8') as f:
            content = f.read()
        
        # We want to replace catch (SQLException e) { 
        # with catch (SQLException e) { e.printStackTrace(); 
        # But we also need to account for multi-catch like catch (SQLException | NullPointerException e)
        
        # Regex to find catch blocks
        pattern = r'(catch\s*\(\s*(?:[\w\.]+\s*\|\s*)*SQLException\s*(?:\|\s*[\w\.]+\s*)*\w+\s*\)\s*\{)'
        
        # Replacement function to add e.printStackTrace() if not already there
        def replacer(match):
            block_start = match.group(1)
            # Find the variable name
            var_match = re.search(r'\s+(\w+)\s*\)', block_start)
            var_name = var_match.group(1) if var_match else 'e'
            
            trace_stmt = f'\n            {var_name}.printStackTrace();'
            return block_start + trace_stmt
            
        new_content = re.sub(pattern, replacer, content)
        
        with open(filepath, 'w', encoding='utf-8') as f:
            f.write(new_content)
        print(f"Injected printStackTrace into {filepath}")
    except Exception as e:
        print(f"Failed to process {filepath}: {e}")
