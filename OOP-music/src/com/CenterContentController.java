package com;

import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Circle;

import java.net.URL;
import java.util.ResourceBundle;

public class CenterContentController implements Initializable {
    
    @FXML private StackPane discContainer;
    @FXML private Circle outerDiscCircle;
    @FXML private Circle innerDiscCircle;
    @FXML private ImageView discIconView;

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        // Managed by MainController
    }

    public StackPane getDiscContainer() { return discContainer; }
    public Circle getOuterDiscCircle() { return outerDiscCircle; }
    public Circle getInnerDiscCircle() { return innerDiscCircle; }
    public ImageView getDiscIconView() { return discIconView; }
}
