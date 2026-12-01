package com.arthenica.differentic.trace;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** An append-only byte sink for one open raw segment. */
interface SegmentSink extends Closeable {

    void write(ByteBuffer record) throws IOException;

    void sync() throws IOException;

    @FunctionalInterface
    interface Factory {
        SegmentSink open(Path path) throws IOException;
    }

    /** Opens the segment as a new file for appending; an existing file is an error. */
    static SegmentSink openFile(Path path) throws IOException {
        FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.APPEND);
        return new SegmentSink() {
            @Override
            public void write(ByteBuffer record) throws IOException {
                while (record.hasRemaining()) {
                    channel.write(record);
                }
            }

            @Override
            public void sync() throws IOException {
                channel.force(true);
            }

            @Override
            public void close() throws IOException {
                channel.close();
            }
        };
    }
}
