package com;

import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;
import javafx.scene.layout.VBox;
import com.musicPlayer.Playlist;

public class LibraryController {

    @FXML
    private VBox leftSidebar;
    
    @FXML
    private Button favoritesBtn;
    
    @FXML
    private Button historyBtn;
    
    @FXML
    private Button top100Btn;
    
    @FXML
    private Button newPlaylistBtn;
    
    @FXML
    private ListView<Playlist> playlistListView;

    public VBox getLeftSidebar() {
        return leftSidebar;
    }

    public Button getFavoritesBtn() {
        return favoritesBtn;
    }

    public Button getHistoryBtn() {
        return historyBtn;
    }

    public Button getTop100Btn() {
        return top100Btn;
    }

    public Button getNewPlaylistBtn() {
        return newPlaylistBtn;
    }

    public ListView<Playlist> getPlaylistListView() {
        return playlistListView;
    }
}
