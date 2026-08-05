package com;

import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.net.URL;
import java.util.ResourceBundle;

public class QueueController implements Initializable {
    
    @FXML private VBox rightSidebar;
    @FXML private ToggleButton nextTabBtn, relatedTabBtn;
    @FXML private ToggleGroup tabGroup;
    @FXML private StackPane sidebarContentStack;
    @FXML private VBox queueTabContent;
    @FXML private StackPane queueHeaderStack;
    @FXML private HBox queueInfoBox;
    @FXML private Label sourceNameLbl;
    @FXML private Button saveQueueBtn;
    @FXML private HBox queueActionsBox;
    @FXML private Button queueShuffleBtn;
    @FXML private Button queueLikeBtn;
    @FXML private Button onQueueLikeBtn;
    @FXML private Button queueAddBtn;
    @FXML private Button queueRepeatBtn;
    @FXML private Button onQueueRepeatBtn;
    @FXML private Button queueShareBtn;
    @FXML private ScrollPane queueScrollPane;
    @FXML private VBox queueContainerVBox;
    @FXML private ScrollPane relatedScrollPane;
    @FXML private VBox relatedContainerVBox;

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        // Initially managed by MainController
    }

    public VBox getRightSidebar() { return rightSidebar; }
    public ToggleButton getNextTabBtn() { return nextTabBtn; }
    public ToggleButton getRelatedTabBtn() { return relatedTabBtn; }
    public ToggleGroup getTabGroup() { return tabGroup; }
    public StackPane getSidebarContentStack() { return sidebarContentStack; }
    public VBox getQueueTabContent() { return queueTabContent; }
    public StackPane getQueueHeaderStack() { return queueHeaderStack; }
    public HBox getQueueInfoBox() { return queueInfoBox; }
    public Label getSourceNameLbl() { return sourceNameLbl; }
    public Button getSaveQueueBtn() { return saveQueueBtn; }
    public HBox getQueueActionsBox() { return queueActionsBox; }
    public Button getQueueShuffleBtn() { return queueShuffleBtn; }
    public Button getQueueLikeBtn() { return queueLikeBtn; }
    public Button getOnQueueLikeBtn() { return onQueueLikeBtn; }
    public Button getQueueAddBtn() { return queueAddBtn; }
    public Button getQueueRepeatBtn() { return queueRepeatBtn; }
    public Button getOnQueueRepeatBtn() { return onQueueRepeatBtn; }
    public Button getQueueShareBtn() { return queueShareBtn; }
    public ScrollPane getQueueScrollPane() { return queueScrollPane; }
    public VBox getQueueContainerVBox() { return queueContainerVBox; }
    public ScrollPane getRelatedScrollPane() { return relatedScrollPane; }
    public VBox getRelatedContainerVBox() { return relatedContainerVBox; }
}
