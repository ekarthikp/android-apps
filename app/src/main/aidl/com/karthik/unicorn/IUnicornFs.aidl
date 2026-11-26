// Binder interface of the Shizuku UserService helper ("fast helper", process com.karthik.unicorn:fs).
// Bump FsWire.PROTOCOL on ANY change to this file, IFsListener.aidl, IShellProcess.aidl or the record format.
package com.karthik.unicorn;

import android.os.ParcelFileDescriptor;
import com.karthik.unicorn.IFsListener;
import com.karthik.unicorn.IShellProcess;

interface IUnicornFs {
    // Shizuku's destroy (wire code 16777115 = FIRST_CALL_TRANSACTION + 16777114). Kills children, System.exit(0).
    void destroy() = 16777114;

    int protocol() = 1;
    int uid() = 2;

    // metadata
    byte[] stat(String path) = 10;
    int exists(String path) = 11;

    // paged sessions (list and walk share next/close)
    int listOpen(String path) = 20;
    int walkOpen(String root, String queryLower, boolean includeHidden, String skipDirName, int maxDepth) = 21;
    byte[] next(int handle, int maxBytes) = 22;
    void close(int handle) = 23;

    // sizes: {bytes, files, folders, complete(1|0)}
    long[] sizeOf(String path, IFsListener listener) = 30;

    // mutations: 0 or a positive errno (FsWire.E_*)
    int mkdirs(String path) = 40;
    int createFile(String path) = 41;
    int rename(String from, String to, boolean replace) = 42;
    int delete(String path, IFsListener listener) = 43;
    int copy(String src, String dst, boolean replace, IFsListener listener) = 44;
    int setModified(String path, long mtimeMs) = 45;

    // content
    ParcelFileDescriptor openFile(String path, int mode, boolean pipe) = 50;
    int lastError() = 51;

    // shell (PrivShell.run and the terminal)
    IShellProcess exec(in String[] cmd, String cwd, IBinder token) = 60;
}
