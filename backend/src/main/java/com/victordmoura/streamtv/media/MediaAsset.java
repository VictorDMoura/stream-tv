package com.victordmoura.streamtv.media;

import java.nio.file.Path;

public record MediaAsset(MediaItem item, Path filePath) {
}
