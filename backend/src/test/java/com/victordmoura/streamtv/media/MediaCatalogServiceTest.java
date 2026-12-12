package com.victordmoura.streamtv.media;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import com.victordmoura.streamtv.config.MediaProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaCatalogServiceTest {

	@Test
	void scansOnlyAllowedExtensionsAndGeneratesDeterministicOpaqueIds(@TempDir Path tempDir) throws Exception {
		Files.writeString(tempDir.resolve("Beta_Movie.mp4"), "video-content");
		Files.writeString(tempDir.resolve("Alpha.Clip.webm"), "webm-content");
		Files.writeString(tempDir.resolve("notes.txt"), "ignore-me");

		MediaProperties properties = new MediaProperties(
				List.of(tempDir.toString()), 1024, Set.of("mp4", "webm")
		);
		MediaCatalogService service = new MediaCatalogService(properties, new PathSecurityValidator());

		List<MediaItem> firstScan = service.listMedia();
		List<MediaItem> secondScan = service.listMedia();

		assertThat(firstScan).hasSize(2);
		assertThat(firstScan).extracting(MediaItem::title).containsExactly("Alpha Clip", "Beta Movie");
		assertThat(firstScan).extracting(MediaItem::contentType).containsExactly("video/webm", "video/mp4");
		assertThat(firstScan.get(0).id()).isEqualTo(secondScan.get(0).id());
		assertThat(firstScan.get(0).id()).doesNotContain("Alpha").doesNotContain("/").doesNotContain("\\");
	}

	@Test
	void rejectsUnknownOrTraversalIds(@TempDir Path tempDir) throws Exception {
		Files.writeString(tempDir.resolve("sample.mp4"), "video");
		MediaProperties properties = new MediaProperties(
				List.of(tempDir.toString()), 1024, Set.of("mp4")
		);
		MediaCatalogService service = new MediaCatalogService(properties, new PathSecurityValidator());

		assertThatThrownBy(() -> service.resolveAsset("../sample.mp4"))
				.isInstanceOf(MediaNotFoundException.class);
		assertThatThrownBy(() -> service.resolveAsset("non-existent-id"))
				.isInstanceOf(MediaNotFoundException.class);
	}

	@Test
	void exposesRelativeFolderWithoutLeakingHostPaths(@TempDir Path tempDir) throws Exception {
		Files.writeString(tempDir.resolve("Root_Movie.mp4"), "root-video");
		Path nested = Files.createDirectories(tempDir.resolve("Series/Anime"));
		Files.writeString(nested.resolve("Episode_01.mkv"), "ep1-video");

		MediaProperties properties = new MediaProperties(
				List.of(tempDir.toString()), 1024, Set.of("mp4", "mkv")
		);
		MediaCatalogService service = new MediaCatalogService(properties, new PathSecurityValidator());

		List<MediaItem> items = service.listMedia();

		assertThat(items).hasSize(2);
		MediaItem episode = items.stream()
				.filter(item -> item.fileName().equals("Episode_01.mkv"))
				.findFirst()
				.orElseThrow();
		MediaItem rootMovie = items.stream()
				.filter(item -> item.fileName().equals("Root_Movie.mp4"))
				.findFirst()
				.orElseThrow();

		assertThat(episode.folder()).isEqualTo("Series/Anime");
		assertThat(episode.folder()).doesNotContain(tempDir.toString());
		assertThat(rootMovie.folder()).isEmpty();
	}
}
