package com;

import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;

import java.net.URL;
import java.util.ResourceBundle;

/**
 * Controller for the top navigation bar (TopBar.fxml).
 * Manages logo, home, back/forward navigation, search field,
 * timer, upload, and settings buttons.
 * Delegates all business logic to MainController via the Mediator pattern.
 */
public class TopBarController implements Initializable {

    @FXML private HBox topBar;
    @FXML private Button logoBtn;
    @FXML private Button homeBtn;
    @FXML private Button backBtn;
    @FXML private Button forwardBtn;
    @FXML private TextField searchField;
    @FXML private Button timerBtn;
    @FXML private Button uploadBtn;
    @FXML private Button settingsBtn;

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        // Sub-controller initialization — wiring is done by MainController
    }

    // --- Getters for MainController to access FXML-injected nodes ---

    public HBox getTopBar() { return topBar; }
    public Button getLogoBtn() { return logoBtn; }
    public Button getHomeBtn() { return homeBtn; }
    public Button getBackBtn() { return backBtn; }
    public Button getForwardBtn() { return forwardBtn; }
    public TextField getSearchField() { return searchField; }
    public Button getTimerBtn() { return timerBtn; }
    public Button getUploadBtn() { return uploadBtn; }
    public Button getSettingsBtn() { return settingsBtn; }

    // --- FXML action handler for settingsBtn (onAction="#showUserScreen" in FXML) ---
    @FXML
    public void showUserScreen() {
        if (MainController.getInstance() != null)
            MainController.getInstance().showUserScreen();
    }
}
