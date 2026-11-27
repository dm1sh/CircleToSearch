package com.dm1sh.CircleToSearch.ocr;
import android.os.SharedMemory;
oneway interface IOcrWorkerCallback {
    void complete(long requestId, int status, in SharedMemory result);
}
