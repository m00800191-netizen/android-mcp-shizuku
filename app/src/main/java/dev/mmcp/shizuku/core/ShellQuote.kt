package dev.mmcp.shizuku.core

/** POSIX shell quoting helpers. Nothing user supplied is ever concatenated raw. */
object ShellQuote {
    /** Wraps [value] in single quotes, escaping embedded single quotes. */
    fun single(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /**
     * `input text` treats spaces as argument separators; %s is the documented
     * way to send a space. Everything else goes through [single].
     */
    fun inputText(value: String): String = single(value.replace(" ", "%s"))
}
