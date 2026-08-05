package com;

import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;

import java.net.URL;
import java.util.ResourceBundle;

public class PlaybackController implements Initializable {

    @FXML private HBox bottomPlayerBar;
    @FXML private Button playButton, pauseButton, nextButton, prevButton;
    @FXML private Button shuffleButton, repeatButton, likeBtn;
    @FXML private Slider progressSlider, volumeSlider;
    @FXML private Label currentTimeLbl, totalTimeLbl;
    @FXML private Label currentSongLabel, currentArtistLabel;
    @FXML private ImageView miniThumbView;
    @FXML private Button onLikeBtn, onShuffleBtn, onRepeatBtn;
    @FXML private Button shareBtn, addToPlaylistBtn;
    @FXML private Button mvBtn, lyricsBtn, volumeBtn, mutedBtn;

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        // Initially managed by MainController
    }

    public HBox getBottomPlayerBar() { return bottomPlayerBar; }
    public Button getPlayButton() { return playButton; }
    public Button getPauseButton() { return pauseButton; }
    public Button getNextButton() { return nextButton; }
    public Button getPrevButton() { return prevButton; }
    public Button getShuffleButton() { return shuffleButton; }
    public Button getRepeatButton() { return repeatButton; }
    public Button getLikeBtn() { return likeBtn; }
    public Slider getProgressSlider() { return progressSlider; }
    public Slider getVolumeSlider() { return volumeSlider; }
    public Label getCurrentTimeLbl() { return currentTimeLbl; }
    public Label getTotalTimeLbl() { return totalTimeLbl; }
    public Label getCurrentSongLabel() { return currentSongLabel; }
    public Label getCurrentArtistLabel() { return currentArtistLabel; }
    public ImageView getMiniThumbView() { return miniThumbView; }
    public Button getOnLikeBtn() { return onLikeBtn; }
    public Button getOnShuffleBtn() { return onShuffleBtn; }
    public Button getOnRepeatBtn() { return onRepeatBtn; }
    public Button getShareBtn() { return shareBtn; }
    public Button getAddToPlaylistBtn() { return addToPlaylistBtn; }
    public Button getMvBtn() { return mvBtn; }
    public Button getLyricsBtn() { return lyricsBtn; }
    public Button getVolumeBtn() { return volumeBtn; }
    public Button getMutedBtn() { return mutedBtn; }
    
    // Handlers defined in FXML to prevent FXML loading errors
    @FXML public void handleLike() {
        if (MainController.getInstance() != null)
            MainController.getInstance().handleLike();
    }
    
    @FXML public void handleAddToPlaylist() {
        if (MainController.getInstance() != null)
            MainController.getInstance().handleAddToPlaylist();
    }
    
    @FXML public void handleVolumeDown(javafx.scene.input.SwipeEvent e) {
        if (MainController.getInstance() != null)
            MainController.getInstance().handleVolumeDown(e);
    }
    
    @FXML public void handleVolumeUp(javafx.scene.input.SwipeEvent e) {
        if (MainController.getInstance() != null)
            MainController.getInstance().handleVolumeUp(e);
    }
}
