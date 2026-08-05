import os
import re

path = r'D:\MUSEEK+\OOP-music\src\com\MainController.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

# Add QueueController injection
if '@FXML private QueueController queueController;' not in content:
    content = content.replace(
        '    @FXML private LibraryController libraryController;',
        '    @FXML private LibraryController libraryController;\n    @FXML private QueueController queueController;'
    )

# Remove @FXML from Queue fields
fields = [
    r'@FXML\s+private VBox rightSidebar;',
    r'@FXML\s+private Button onQueueLikeBtn;',
    r'@FXML\s+private Button onQueueRepeatBtn;',
    r'@FXML\s+private Button queueAddBtn;',
    r'@FXML\s+private Button queueRepeatBtn;',
    r'@FXML\s+private Button queueShuffleBtn;',
    r'@FXML\s+private Button queueLikeBtn;',
    r'@FXML\s+private Button queueShareBtn;',
    r'@FXML\s+private ToggleButton nextTabBtn, relatedTabBtn;',
    r'@FXML\s+private ToggleGroup tabGroup;',
    r'@FXML\s+private ScrollPane queueScrollPane, relatedScrollPane;',
    r'@FXML\s+private VBox queueContainerVBox, relatedContainerVBox, queueTabContent;'
]

for field in fields:
    replacement = field.replace(r'@FXML\s+', '')
    content = re.sub(field, replacement, content)

# Inject the initialization logic
# Find the end of the topBarController if block
queue_init = '''
        if (queueController != null) {
            rightSidebar = queueController.getRightSidebar();
            onQueueLikeBtn = queueController.getOnQueueLikeBtn();
            onQueueRepeatBtn = queueController.getOnQueueRepeatBtn();
            queueAddBtn = queueController.getQueueAddBtn();
            queueRepeatBtn = queueController.getQueueRepeatBtn();
            queueShuffleBtn = queueController.getQueueShuffleBtn();
            queueLikeBtn = queueController.getQueueLikeBtn();
            queueShareBtn = queueController.getQueueShareBtn();
            nextTabBtn = queueController.getNextTabBtn();
            relatedTabBtn = queueController.getRelatedTabBtn();
            tabGroup = queueController.getTabGroup();
            queueScrollPane = queueController.getQueueScrollPane();
            relatedScrollPane = queueController.getRelatedScrollPane();
            queueContainerVBox = queueController.getQueueContainerVBox();
            relatedContainerVBox = queueController.getRelatedContainerVBox();
            queueTabContent = queueController.getQueueTabContent();
        }'''

if 'queueController != null' not in content:
    content = content.replace(
        '            playlistListView = libraryController.getPlaylistListView();\n        }',
        '            playlistListView = libraryController.getPlaylistListView();\n        }' + queue_init
    )

with open(path, 'w', encoding='utf-8') as f:
    f.write(content)
