import os
import re

path = r'D:\MUSEEK+\OOP-music\src\com\MainController.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

# Add CenterContentController injection
if '@FXML private CenterContentController centerContentController;' not in content:
    content = content.replace(
        '    @FXML private QueueController queueController;',
        '    @FXML private QueueController queueController;\n    @FXML private CenterContentController centerContentController;'
    )

# Remove @FXML from Disc fields
content = re.sub(r'@FXML\s+private StackPane discContainer;', r'private StackPane discContainer;', content)
content = re.sub(r'@FXML\s+private Circle outerDiscCircle, innerDiscCircle;', r'private Circle outerDiscCircle, innerDiscCircle;', content)
content = re.sub(r'@FXML\s+private ImageView discIconView;', r'private ImageView discIconView;', content)

# Inject the initialization logic
# Find the end of the queueController if block
center_init = '''
        if (centerContentController != null) {
            discContainer = centerContentController.getDiscContainer();
            outerDiscCircle = centerContentController.getOuterDiscCircle();
            innerDiscCircle = centerContentController.getInnerDiscCircle();
            discIconView = centerContentController.getDiscIconView();
        }'''

if 'centerContentController != null' not in content:
    content = content.replace(
        '            queueTabContent = queueController.getQueueTabContent();\n        }',
        '            queueTabContent = queueController.getQueueTabContent();\n        }' + center_init
    )

with open(path, 'w', encoding='utf-8') as f:
    f.write(content)
print('MainController updated with CenterContentController.')
