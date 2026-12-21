package app.klipino;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;

/** Serves the test APK's generated pictures, so a copied image reaches the clipboard as a content URI. */
public class SyntheticImageProvider extends ContentProvider {
    public boolean onCreate() { return true; }
    /** A picture file put into the files folder by hand, under /file/. */
    static final String REAL="[A-Za-z0-9_-]+\\.(png|jpg|jpeg|webp|gif)";
    public String getType(Uri uri) {
        String name=String.valueOf(uri.getLastPathSegment());
        return name.endsWith(".jpg") || name.endsWith(".jpeg")?"image/jpeg":name.endsWith(".webp")?"image/webp":name.endsWith(".gif")?"image/gif":"image/png";
    }
    public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        String name=uri.getLastPathSegment();
        if(name!=null && uri.getPathSegments().size()==2 && "file".equals(uri.getPathSegments().get(0)) && name.matches(REAL))
            return ParcelFileDescriptor.open(new File(getContext().getFilesDir(),name),ParcelFileDescriptor.MODE_READ_ONLY);
        if(name==null || !name.matches("synthetic-\\d+\\.png"))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(new File(getContext().getCacheDir(),name),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri uri,String[] projection,String selection,String[] arguments,String order) { return null; }
    public Uri insert(Uri uri,ContentValues values) { return null; }
    public int delete(Uri uri,String selection,String[] arguments) { return 0; }
    public int update(Uri uri,ContentValues values,String selection,String[] arguments) { return 0; }
}
