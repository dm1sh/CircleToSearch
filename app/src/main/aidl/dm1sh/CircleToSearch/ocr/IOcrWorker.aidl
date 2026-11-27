package dm1sh.CircleToSearch.ocr;
import android.os.SharedMemory;
import dm1sh.CircleToSearch.ocr.IOcrWorkerCallback;
interface IOcrWorker {
    void submit(long requestId, String packId, in SharedMemory pixels, int width, int height, int rowBytes, IOcrWorkerCallback callback);
    void cancel(long requestId);
    void shutdown();
}
