package com.victordmoura.streamtv.preferences;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class UserStateController {

	private final UserStateService userStateService;

	public UserStateController(UserStateService userStateService) {
		this.userStateService = userStateService;
	}

	@GetMapping("/preferences")
	public UserPreferences getPreferences() {
		return userStateService.getPreferences();
	}

	@PutMapping("/preferences")
	public UserPreferences updatePreferences(@Valid @RequestBody UserPreferences preferences) {
		return userStateService.updatePreferences(preferences);
	}

	@GetMapping("/progress")
	public List<PlaybackProgress> listProgress() {
		return userStateService.listProgress();
	}

	@PutMapping("/progress/{mediaId}")
	public PlaybackProgress updateProgress(
			@PathVariable String mediaId,
			@Valid @RequestBody UpdateProgressRequest request
	) {
		return userStateService.updateProgress(mediaId, request);
	}

	@DeleteMapping("/progress/{mediaId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void clearProgress(@PathVariable String mediaId) {
		userStateService.clearProgress(mediaId);
	}
}
