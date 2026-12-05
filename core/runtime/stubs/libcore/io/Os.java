package libcore.io;

/** Compile-only: the calls HMG-API uses of the car's libcore.io.Os. */
public interface Os {
    void close(java.io.FileDescriptor fd) throws ErrnoException;

    void shutdown(java.io.FileDescriptor fd, int how) throws ErrnoException;
}
