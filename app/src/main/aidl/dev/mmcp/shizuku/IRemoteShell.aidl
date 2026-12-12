package dev.mmcp.shizuku;

/**
 * Implemented by ShellService, which Shizuku starts in its own process so the
 * code runs with the shell (uid 2000) or root (uid 0) identity.
 */
interface IRemoteShell {
    /** Runs `sh -c command` and returns JSON: exit_code, stdout, stderr, timed_out. */
    String execText(String command, long timeoutMs, String workdir);

    /** Writes or appends one chunk of bytes; kept under the binder transaction limit. */
    boolean writeChunk(String path, boolean append, in byte[] data);

    /** Reads up to length bytes at offset. */
    byte[] readChunk(String path, long offset, int length);

    long fileSize(String path);

    /** `id` output of the remote process. */
    String identity();
}
