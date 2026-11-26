// A process started by the helper (same shape as Shizuku's IRemoteProcess). Bump FsWire.PROTOCOL on any change.
package com.karthik.unicorn;

import android.os.ParcelFileDescriptor;

interface IShellProcess {
    ParcelFileDescriptor getOutputStream() = 1;
    ParcelFileDescriptor getInputStream() = 2;
    ParcelFileDescriptor getErrorStream() = 3;
    int waitFor() = 4;
    int exitValue() = 5;
    boolean alive() = 6;
    void destroy() = 7;
}
