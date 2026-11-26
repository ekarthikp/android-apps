// Progress and cancel channel from the helper back to the app. Bump FsWire.PROTOCOL on any change.
package com.karthik.unicorn;

interface IFsListener {
    oneway void onProgress(String name, long bytesDelta) = 1;
    boolean isActive() = 2;
}
