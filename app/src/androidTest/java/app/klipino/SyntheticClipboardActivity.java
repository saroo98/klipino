package app.klipino;

import android.app.Activity;
import android.content.*;
import android.os.*;
import android.widget.TextView;
import java.util.Arrays;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Standalone test-APK Activity: Android classes only, independent of the target's Kotlin runtime. */
public class SyntheticClipboardActivity extends Activity {
    public static final String ACTION="app.klipino.test.WRITE_SYNTHETIC";
    public static final String READ_HASH="app.klipino.test.READ_HASH";
    public static final String CHECKPOINT="app.klipino.test.CHECKPOINT";
    public static final String RESTORE="app.klipino.test.RESTORE";
    public static final String READ_SYNTHETIC_STATE="app.klipino.test.READ_SYNTHETIC_STATE";
    /** Copies a generated picture ("seed" picks its colour) the way a gallery or browser does: as a content URI. */
    public static final String WRITE_IMAGE="app.klipino.test.WRITE_IMAGE";
    /** Opens the image on the clipboard as any pasting app would and reports its size. */
    public static final String READ_IMAGE="app.klipino.test.READ_IMAGE";
    /** Shows a focused text field, to check that Quick copy pastes into the app underneath. */
    public static final String PASTE_TARGET="app.klipino.test.PASTE_TARGET";
    private static ClipData checkpoint;
    private static boolean checkpointReady;
    private boolean copied;
    private TextView message;
    private final java.util.HashSet<String> written=new java.util.HashSet<>();
    private final BroadcastReceiver writer=new BroadcastReceiver() {
        public void onReceive(Context context,Intent event) {
            // The caller resends a request until it is confirmed. Never write the same token twice.
            String token=event.getStringExtra("token");
            if(token!=null && written.contains(token))return;
            setIntent(event);copied=false;write();
        }
    };
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag") // API 30-32 have no flag; the receiver must be exported for adb.
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        message=new TextView(this);message.setText("Klipino synthetic clipboard test");message.setTextSize(22f);setContentView(message);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(writer,new IntentFilter(ACTION),Context.RECEIVER_EXPORTED);
        else registerReceiver(writer,new IntentFilter(ACTION));
        pasteTarget();
    }
    public void onDestroy() { unregisterReceiver(writer);super.onDestroy(); }
    public void onNewIntent(Intent event) { super.onNewIntent(event);setIntent(event);copied=false;pasteTarget();write(); }
    private void pasteTarget() {
        if(!PASTE_TARGET.equals(getIntent().getAction())) {
            // Every other action reports through the message, which the paste field replaced.
            if(message.getParent()==null)setContentView(message);
            return;
        }
        if(getIntent().getBooleanExtra("web",false)) { webTarget();return; }
        android.widget.EditText field=new android.widget.EditText(this);field.setHint("Paste target");setContentView(field);field.requestFocus();
    }
    /** A web page's own text field: pasting there goes through the browser engine, not through a text view. */
    @android.annotation.SuppressLint("SetJavaScriptEnabled") // A fixed local page; the script only reads the field back.
    private void webTarget() {
        final android.webkit.WebView page=new android.webkit.WebView(this);page.getSettings().setJavaScriptEnabled(true);
        final TextView mirror=new TextView(this);mirror.setText("Web field: ");
        android.widget.LinearLayout column=new android.widget.LinearLayout(this);column.setOrientation(android.widget.LinearLayout.VERTICAL);
        column.addView(mirror);column.addView(page,new android.widget.LinearLayout.LayoutParams(-1,600));setContentView(column);
        page.loadDataWithBaseURL(null,"<textarea id=f style='width:95%;height:200px;font-size:20px'></textarea>","text/html","utf-8",null);
        final android.os.Handler handler=new android.os.Handler(getMainLooper());
        handler.postDelayed(new Runnable() { public void run() {
            if(isDestroyed() || mirror.getParent()==null || mirror.getRootView()!=getWindow().getDecorView())return;
            page.evaluateJavascript("document.getElementById('f').value",value -> mirror.setText("Web field: "+value));
            handler.postDelayed(this,500);
        } },500);
    }
    public void onWindowFocusChanged(boolean focused) { super.onWindowFocusChanged(focused);if(focused)write(); }
    private void write() {
        String action=getIntent().getAction();
        if(copied || !hasWindowFocus() || (!ACTION.equals(action) && !WRITE_IMAGE.equals(action) && !READ_IMAGE.equals(action) && !READ_HASH.equals(action) && !CHECKPOINT.equals(action) && !RESTORE.equals(action) && !READ_SYNTHETIC_STATE.equals(action)))return;
        copied=true;
        if(READ_SYNTHETIC_STATE.equals(action)) {
            ClipData current=getSystemService(ClipboardManager.class).getPrimaryClip();
            boolean fixture=current!=null && current.getItemCount()==1 && "Synthetic_private".equals(String.valueOf(current.getItemAt(0).getText()));
            boolean marked=fixture && current.getDescription().getExtras()!=null && current.getDescription().getExtras().getBoolean("android.content.extra.IS_SENSITIVE",false);
            message.setText("Synthetic clipboard state: fixture="+fixture+", marked="+marked);return;
        }
        if(CHECKPOINT.equals(action)) {
            if(checkpointReady) { message.setText("Clipboard checkpoint already held");return; }
            ClipData current=getSystemService(ClipboardManager.class).getPrimaryClip();
            if(current!=null && (current.getItemCount()!=1 || current.getItemAt(0).getText()==null ||
                current.getItemAt(0).getUri()!=null || current.getItemAt(0).getIntent()!=null ||
                (current.getDescription().getExtras()!=null && current.getDescription().getExtras().getBoolean("android.content.extra.IS_SENSITIVE",false)))) {
                message.setText("Clipboard checkpoint refused");return;
            }
            // In this separate foreground process only. Never write the user's value to disk or output.
            checkpoint=current==null ? null : new ClipData(current);checkpointReady=true;
            message.setText("Clipboard checkpoint ready");return;
        }
        if(RESTORE.equals(action)) {
            if(!checkpointReady) { message.setText("Clipboard checkpoint unavailable");return; }
            ClipboardManager manager=getSystemService(ClipboardManager.class);
            if(checkpoint==null)manager.clearPrimaryClip();else manager.setPrimaryClip(checkpoint);
            ClipData restored=manager.getPrimaryClip();
            boolean equal=checkpoint==null ? restored==null : restored!=null &&
                java.util.Objects.equals(checkpoint.getItemAt(0).getText().toString(),restored.getItemAt(0).getText().toString()) &&
                java.util.Objects.equals(checkpoint.getItemAt(0).getHtmlText(),restored.getItemAt(0).getHtmlText());
            if(equal) { checkpoint=null;checkpointReady=false; }
            message.setText(equal ? "Clipboard checkpoint restored" : "Clipboard checkpoint restore failed");return;
        }
        if(READ_HASH.equals(action)) {
            // Foreground test-only verification: do not alter or display clipboard text.
            ClipData current=getSystemService(ClipboardManager.class).getPrimaryClip();
            CharSequence value=current!=null && current.getItemCount()>0 ? current.getItemAt(0).getText() : null;
            if(value==null) { message.setText("Clipboard has no plain text");return; }
            try {
                byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.toString().getBytes(StandardCharsets.UTF_8));
                StringBuilder hash=new StringBuilder();
                for(byte part:digest)hash.append(String.format(java.util.Locale.ROOT,"%02x",part & 255));
                message.setText("Clipboard SHA-256: "+hash);
            } catch(java.security.NoSuchAlgorithmException error) { throw new AssertionError(error); }
            return;
        }
        if(READ_IMAGE.equals(action)) {
            ClipData current=getSystemService(ClipboardManager.class).getPrimaryClip();
            android.net.Uri uri=current!=null && current.getItemCount()==1 ? current.getItemAt(0).getUri() : null;
            if(uri==null) { message.setText("Clipboard has no image");return; }
            try(java.io.InputStream input=getContentResolver().openInputStream(uri)) {
                if(getIntent().getBooleanExtra("partial",false)) {
                    // Like an app that only looks at the header and closes the file.
                    message.setText("Clipboard image header "+input.read(new byte[64])+" bytes");return;
                }
                // Through a file, so a large image is checked byte for byte without holding it in memory.
                java.io.File copy=new java.io.File(getCacheDir(),"read-image.bin");
                java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");long total=0;
                try(java.io.FileOutputStream output=new java.io.FileOutputStream(copy)) {
                    byte[] buffer=new byte[65536];int read;
                    while((read=input.read(buffer))>=0) { digest.update(buffer,0,read);output.write(buffer,0,read);total+=read; }
                }
                android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();bounds.inJustDecodeBounds=true;
                android.graphics.BitmapFactory.decodeFile(copy.getPath(),bounds);copy.delete();
                message.setText(bounds.outWidth<=0 ? "Clipboard image unreadable" : "Clipboard image "+bounds.outWidth+"x"+bounds.outHeight+" "+current.getDescription().getMimeType(0)+" from "+uri.getAuthority()+" bytes="+total+" sha="+hex(digest.digest()));
            } catch(Exception error) { message.setText("Clipboard image failed "+error.getClass().getSimpleName()); }
            return;
        }
        if(WRITE_IMAGE.equals(action) && getIntent().getStringExtra("file")!=null) {
            // A real picture placed in this app's files folder (adb push, then run-as cp): formats other than the generated PNG.
            String named=getIntent().getStringExtra("file");java.io.File real=new java.io.File(getFilesDir(),named);
            if(!named.matches(SyntheticImageProvider.REAL) || !real.isFile()) { message.setText("No such picture: "+named);return; }
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newUri(getContentResolver(),"Picture",
                android.net.Uri.parse("content://"+getPackageName()+".images/file/"+named)));
            message.setText("Picture copied "+named+" bytes="+real.length());return;
        }
        if(WRITE_IMAGE.equals(action)) {
            int seed=getIntent().getIntExtra("seed",1);
            android.graphics.Bitmap picture=android.graphics.Bitmap.createBitmap(640,480,android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas=new android.graphics.Canvas(picture);
            canvas.drawColor(android.graphics.Color.HSVToColor(new float[]{(seed*47)%360,0.6f,0.9f}));
            android.graphics.Paint paint=new android.graphics.Paint();paint.setTextSize(120f);paint.setColor(android.graphics.Color.WHITE);
            canvas.drawText("#"+seed,200f,280f,paint);
            if(getIntent().getBooleanExtra("big",false)) {
                // Noise does not compress: a file of a few megabytes, like a photo.
                picture=android.graphics.Bitmap.createBitmap(1100,1100,android.graphics.Bitmap.Config.ARGB_8888);
                int[] pixels=new int[1100*1100];java.util.Random random=new java.util.Random(seed);
                for(int index=0;index<pixels.length;index++)pixels[index]=0xff000000|random.nextInt(0x1000000);
                picture.setPixels(pixels,0,1100,0,0,1100,1100);
            }
            java.io.File file=new java.io.File(getCacheDir(),"synthetic-"+seed+".png");
            String written;
            try {
                java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");long total=0;
                try(java.io.OutputStream output=new java.security.DigestOutputStream(new java.io.FileOutputStream(file),digest)) {
                    picture.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);
                    // "megabytes" pads the file after the picture's end, like the extra data a camera adds: a large file that still decodes.
                    byte[] padding=new byte[1<<20];java.util.Random random=new java.util.Random(seed);
                    for(int megabyte=0;megabyte<getIntent().getIntExtra("megabytes",0);megabyte++) { random.nextBytes(padding);output.write(padding); }
                }
                written=" bytes="+file.length()+" sha="+hex(digest.digest());
            } catch(java.io.IOException|java.security.NoSuchAlgorithmException error) { throw new AssertionError(error); }
            android.net.Uri uri=android.net.Uri.parse("content://"+getPackageName()+".images/"+file.getName());
            ClipData image=ClipData.newUri(getContentResolver(),"Synthetic image",uri);
            // "count" copies several pictures at once, like a gallery selection.
            for(int extra=1;extra<getIntent().getIntExtra("count",1);extra++) {
                java.io.File more=new java.io.File(getCacheDir(),"synthetic-"+(seed+extra)+".png");
                android.graphics.Bitmap other=android.graphics.Bitmap.createBitmap(320,240,android.graphics.Bitmap.Config.ARGB_8888);
                android.graphics.Canvas otherCanvas=new android.graphics.Canvas(other);
                otherCanvas.drawColor(android.graphics.Color.HSVToColor(new float[]{((seed+extra)*47)%360,0.6f,0.9f}));
                otherCanvas.drawText("#"+(seed+extra),90f,150f,paint);
                try(java.io.FileOutputStream output=new java.io.FileOutputStream(more)) { other.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output); }
                catch(java.io.IOException error) { throw new AssertionError(error); }
                image.addItem(new ClipData.Item(android.net.Uri.parse("content://"+getPackageName()+".images/"+more.getName())));
            }
            if(getIntent().getBooleanExtra("sensitive",false)) {
                PersistableBundle extras=new PersistableBundle();extras.putBoolean("android.content.extra.IS_SENSITIVE",true);image.getDescription().setExtras(extras);
            }
            getSystemService(ClipboardManager.class).setPrimaryClip(image);
            message.setText("Synthetic image copied "+seed+written);return;
        }
        String value=getIntent().getStringExtra("text");if(value==null)value="";
        if(getIntent().getBooleanExtra("oversized",false)) { char[] chars=new char[65537];Arrays.fill(chars,'x');value=new String(chars); }
        ClipData clip=ClipData.newPlainText("Synthetic validation",value);
        if(getIntent().getBooleanExtra("sensitive",false)) {
            PersistableBundle extras=new PersistableBundle();extras.putBoolean("android.content.extra.IS_SENSITIVE",true);clip.getDescription().setExtras(extras);
        }
        String token=getIntent().getStringExtra("token");
        try {
            getSystemService(ClipboardManager.class).setPrimaryClip(clip);
        } catch(SecurityException error) {
            // Android 13 can reject a DeviceConfig read before writing. Let live resend the unconfirmed token.
            if(Build.VERSION.SDK_INT!=33 || token==null ||
                    !("Package android does not belong to "+android.os.Process.myUid()).equals(error.getMessage()))throw error;
            android.util.Log.w("KlipWriter","Android rejected a synthetic clipboard write",error);
            return;
        }
        if(token!=null)written.add(token);
        message.setText(token==null ? "Synthetic text copied" : "Synthetic text copied "+token);
    }
    /** The first 8 bytes are enough to tell two files apart in a test. */
    private static String hex(byte[] digest) {
        StringBuilder text=new StringBuilder();
        for(int index=0;index<8;index++)text.append(String.format(java.util.Locale.ROOT,"%02x",digest[index] & 255));
        return text.toString();
    }
}
