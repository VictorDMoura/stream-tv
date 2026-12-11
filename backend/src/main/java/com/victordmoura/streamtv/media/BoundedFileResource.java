package com.victordmoura.streamtv.media;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.springframework.core.io.AbstractResource;

public class BoundedFileResource extends AbstractResource {

	private final Path path;
	private final long start;
	private final long length;

	public BoundedFileResource(Path path, long start, long length) {
		this.path = path;
		this.start = start;
		this.length = length;
	}

	@Override
	public String getDescription() {
		return "Bounded file [" + path.getFileName() + "] bytes=" + start + "-" + (start + length - 1);
	}

	@Override
	public long contentLength() {
		return length;
	}

	@Override
	public InputStream getInputStream() throws IOException {
		FileChannel channel = FileChannel.open(path, StandardOpenOption.READ);
		try {
			channel.position(start);
			return new BoundedChannelInputStream(channel, length);
		}
		catch (IOException ex) {
			channel.close();
			throw ex;
		}
	}

	private static final class BoundedChannelInputStream extends InputStream {

		private final FileChannel channel;
		private long remaining;

		private BoundedChannelInputStream(FileChannel channel, long length) {
			this.channel = channel;
			this.remaining = length;
		}

		@Override
		public int read() throws IOException {
			if (remaining <= 0) {
				return -1;
			}
			byte[] single = new byte[1];
			int read = read(single, 0, 1);
			return read == -1 ? -1 : (single[0] & 0xFF);
		}

		@Override
		public int read(byte[] buffer, int offset, int maxLength) throws IOException {
			if (remaining <= 0) {
				return -1;
			}
			int toRead = (int) Math.min(maxLength, remaining);
			ByteBuffer byteBuffer = ByteBuffer.wrap(buffer, offset, toRead);
			int read = channel.read(byteBuffer);
			if (read > 0) {
				remaining -= read;
			}
			return read;
		}

		@Override
		public void close() throws IOException {
			channel.close();
		}
	}
}
