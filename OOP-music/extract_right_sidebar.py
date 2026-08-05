import os

main_layout_path = r'D:\MUSEEK+\OOP-music\src\com\MainLayout.fxml'
with open(main_layout_path, 'r', encoding='utf-8') as f:
    content = f.read()

start_str = '<right>\n         <VBox fx:id="rightSidebar"'
end_str = '</VBox>\n      </right>'

if start_str in content and end_str in content:
    start_idx = content.find(start_str)
    end_idx = content.find(end_str) + len('</VBox>')
    
    right_sidebar_block = content[start_idx + len('<right>\n         '):end_idx]
    
    right_sidebar_fxml = '''<?xml version="1.0" encoding="UTF-8"?>

<?import javafx.geometry.Insets?>
<?import javafx.scene.control.Button?>
<?import javafx.scene.control.Label?>
<?import javafx.scene.control.ScrollPane?>
<?import javafx.scene.control.ToggleButton?>
<?import javafx.scene.control.ToggleGroup?>
<?import javafx.scene.image.Image?>
<?import javafx.scene.image.ImageView?>
<?import javafx.scene.layout.BorderPane?>
<?import javafx.scene.layout.HBox?>
<?import javafx.scene.layout.Region?>
<?import javafx.scene.layout.StackPane?>
<?import javafx.scene.layout.VBox?>
<?import javafx.scene.text.Font?>
<?import javafx.geometry.Rectangle2D?>

''' + right_sidebar_block.replace('<VBox fx:id="rightSidebar"', '<VBox xmlns="http://javafx.com/javafx/21" xmlns:fx="http://javafx.com/fxml/1" fx:controller="com.QueueController" fx:id="rightSidebar"')

    with open(r'D:\MUSEEK+\OOP-music\src\com\RightSidebar.fxml', 'w', encoding='utf-8') as f:
        f.write(right_sidebar_fxml)
    
    new_content = content[:start_idx] + '<right>\n         <fx:include fx:id="queue" source="RightSidebar.fxml" BorderPane.alignment="CENTER" />\n      </right>' + content[content.find(end_str) + len(end_str):]
    
    with open(main_layout_path, 'w', encoding='utf-8') as f:
        f.write(new_content)
    
    print('Extraction complete.')
else:
    print('Could not find right sidebar block.')
