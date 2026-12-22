package com.sofa.remote;

import javax.net.ssl.*;
import java.security.cert.X509Certificate;
import java.security.cert.CertificateException;
import java.security.MessageDigest;
import java.net.InetSocketAddress;
import java.net.Socket;
import android.app.AlertDialog;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String PREFS = "sofa";
    private static final String LAN_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final int REQUEST_LAN = 41;
    private static final int BG = 0xff10110f;
    private static final int PANEL = 0xff1b1c18;
    private static final int LINE = 0xff373830;
    private static final int INK = 0xffeeede6;
    private static final int MUTED = 0xffa1a196;
    private static final int ACCENT = 0xffc5ee78;

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private String host;
    private volatile String token;
    private volatile SSLSocketFactory factory;
    private boolean online, probing, moving;
    private int pendingX, pendingY, wheel;
    private long lastMotion;
    private String draft = "";
    private EditText editor;
    private Nearby nearby;
    private LinearLayout choices;
    private EditText addressField;
    private boolean foreground, asked;
    private final java.util.Set<String> discovered=new java.util.HashSet<>();
    private final Runnable endSearch=()->{
        stopSearch();
        if(token.isEmpty() && discovered.isEmpty())this.status.setText("NO PC FOUND");
    };
    private void stopSearch(){
        main.removeCallbacks(endSearch);
        if(nearby!=null)nearby.stop();
        nearby=null;
    }
    private void findPC(){
        if(!foreground || nearby!=null)return;
        String id=prefs.getString("fingerprint","");
        String expected=token.isEmpty()?"":"Sofa-"+id.substring(0,16);
        if(token.isEmpty()){
            choices.removeAllViews();
            discovered.clear();
            status.setText("SEARCHING");
        }
        nearby=new Nearby(getSystemService(android.net.nsd.NsdManager.class),expected,(name,ip)->{
            String base=normalizeHost(ip);
            if(token.isEmpty()){
                if(!discovered.add(ip))return;
                Button option=button(name+"   ·   "+ip,false);
                option.setOnClickListener(v->addressField.setText(ip));
                addTop(choices,option,5);
                if(discovered.size()==1 && !addressField.hasFocus())addressField.setText(ip);
                status.setText("PC FOUND");
            }else if(!online && !base.equals(host)){
                host=base;
                status.setText("CHECKING");
                action("ping",new JSONObject());
            }
        });
        nearby.start();
        main.postDelayed(endSearch,8500);
    }
    private void resumeControl(){
        if(!foreground)return;
        if(token.isEmpty())findPC();
        else {
            main.removeCallbacks(heartbeat);
            heartbeat.run();
        }
    }
    private void managePC(){
        EditText ip=field("PC address",InputType.TYPE_CLASS_TEXT);
        ip.setText(Uri.parse(host).getHost());
        new AlertDialog.Builder(this).setTitle("Paired PC").setView(ip)
            .setMessage("Sofa finds your PC automatically. You can also enter its current address. Forget removes the pairing on this phone. If the PC is offline, revoke it in the Windows tray too.")
            .setPositiveButton("Reconnect",(d,w)->{
                try{
                    host=normalizeHost(ip.getText().toString());
                    online=false;
                    action("ping",new JSONObject());
                }catch(IllegalArgumentException e){Toast.makeText(this,e.getMessage(),Toast.LENGTH_SHORT).show();}
            }).setNeutralButton("Forget PC",(d,w)->disconnect())
            .setNegativeButton("Cancel",null).show();
    }
    private final Runnable heartbeat = new Runnable() {
        public void run() {
            if (!token.isEmpty() && !probing && (Build.VERSION.SDK_INT<37 ||
                    checkSelfPermission(LAN_PERMISSION)==PackageManager.PERMISSION_GRANTED)) {
                probing=true;
                action("ping",new JSONObject(), ok -> probing=false);
            }
            main.postDelayed(this,4000);
        }
    };
    @Override protected void onResume() {
        super.onResume();
        foreground=true;
        if(Build.VERSION.SDK_INT<37 || checkSelfPermission(LAN_PERMISSION)==PackageManager.PERMISSION_GRANTED)resumeControl();
        else if(!asked){asked=true;requireLanAccess(this::resumeControl);}
    }
    @Override protected void onPause() {
        main.removeCallbacks(heartbeat);
        online=false;
        foreground=false;
        stopSearch();
        super.onPause();
    }
    private static String code(X509Certificate cert) throws Exception {
        StringBuilder hex=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()))
            hex.append(String.format(java.util.Locale.US,"%02X",b & 255));
        return hex.toString();
    }
    private static SSLSocketFactory pinned(String expected, String[] observed) throws Exception {
        SSLContext ctx=SSLContext.getInstance("TLS");
        ctx.init(null,new TrustManager[]{new X509TrustManager(){
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            public void checkClientTrusted(X509Certificate[] c,String a) throws CertificateException {
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] c,String a) throws CertificateException {
                try {
                    c[0].checkValidity();
                    String actual=code(c[0]);
                    if(observed!=null) observed[0]=actual;
                    if(!actual.equals(expected)) throw new CertificateException("Identity changed");
                } catch(Exception e){throw new CertificateException(e);}
            }
        }},null);
        return ctx.getSocketFactory();
    }
    private void confirmPC(String base,String pin,Button button) {
        network.execute(()->{
            String[] seen=new String[1];
            String ip=Uri.parse(base).getHost();
            try(Socket raw=new Socket()){
                raw.connect(new InetSocketAddress(ip,8765),3000);
                raw.setSoTimeout(4000);
                // Discovery deliberately aborts before any application data is sent.
                try(SSLSocket probe=(SSLSocket)pinned("",seen).createSocket(raw,ip,8765,true)){
                    probe.startHandshake();
                }
            } catch(Exception ignored){}
            main.post(()->{
                if(isDestroyed())return;
                button.setEnabled(true);
                if(seen[0]==null){
                    Toast.makeText(this,"Cannot reach Sofa. Check the PC address and tray menu.",Toast.LENGTH_LONG).show();
                    return;
                }
                new AlertDialog.Builder(this).setTitle("Confirm your PC")
                    .setMessage("Compare with the code in Sofa on Windows.\n\n"+seen[0].substring(0,16))
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Codes match",(d,w)->pairVerified(base,pin,button,seen[0])).show();
            });
        });
    }

    private TextView status;
    private Runnable afterLanGrant;
    private Runnable afterLanDenied;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        host = prefs.getString("host", "");
        prefs.edit().remove("token").apply();
        try{token=PhoneKey.open(prefs.getString("trusted",""));}catch(Exception e){token="";}
        host=host.replace("http://","https://");
        try {
            String saved=prefs.getString("fingerprint","");
            if(saved.length()!=64) token="";
            else factory=pinned(saved,null);
        } catch(Exception e){token="";}
        showScreen();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        network.shutdownNow();
        super.onDestroy();
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void showScreen() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        if(Build.VERSION.SDK_INT>=30) page.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars() |
                android.view.WindowInsets.Type.ime() | android.view.WindowInsets.Type.displayCutout());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            return insets;
        });

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(22), dp(14), dp(22), dp(12));
        TextView title = label("Sofa", 23, INK, true);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        status = label(token.isEmpty() ? "NOT PAIRED" : "CHECKING", 10,
                token.isEmpty() ? MUTED : ACCENT, true);
        header.addView(status);
        page.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), dp(22));
        scroll.addView(content);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(page);

        if (token.isEmpty()) showPair(content);
        else showRemote(content);
    }

    private void showPair(LinearLayout content) {
        content.addView(label("YOUR DESK, FROM THE COUCH", 10, ACCENT, true));
        TextView headline = label("Pair your PC", 33, INK, true);
        addTop(content, headline, 9);
        TextView intro = label("Choose Pair new device on your computer. Select the matching PC below or enter its address.", 14, MUTED, false);
        intro.setLineSpacing(dp(3), 1f);
        addTop(content, intro, 7);

        EditText address = field("Computer address · e.g. 192.168.1.20", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setSingleLine(true);
        address.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        addressField=address;
        choices=new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        addTop(content,choices,12);
        Button scan=smallButton("Find nearby PCs");
        scan.setOnClickListener(v->requireLanAccess(()->{stopSearch();findPC();}));
        addTop(content,scan,8);
        if(!host.isEmpty())address.setText(Uri.parse(host).getHost());
        addTop(content, address, 23);

        EditText pin = field("Six digit PIN", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setSingleLine(true);
        pin.setLetterSpacing(0.35f);
        pin.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(6)});
        addTop(content, pin, 10);

        Button pair = button("Pair and remember this phone", true);
        addTop(content, pair, 12);
        pair.setOnClickListener(v -> requireLanAccess(() -> connect(address.getText().toString(), pin.getText().toString(), pair)));
        TextView tip = label("Compare the code on both screens. This phone stays paired until you forget it here or revoke it on the PC.", 11, MUTED, false);
        tip.setLineSpacing(dp(2), 1f);
        addTop(content, tip, 19);
    }

    private void showRemote(LinearLayout content) {
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView headline = label("Your PC, in reach.", 22, INK, true);
        top.addView(headline, new LinearLayout.LayoutParams(0, dp(44), 1));
        Button disconnect = smallButton("Manage PC");
        top.addView(disconnect);
        disconnect.setOnClickListener(v -> managePC());
        content.addView(top);
        addTop(content, label("TOUCHPAD", 10, ACCENT, true), 16);

        TouchPad pad = new TouchPad(this);
        LinearLayout.LayoutParams padParams = new LinearLayout.LayoutParams(-1, dp(248));
        padParams.topMargin = dp(9);
        content.addView(pad, padParams);

        LinearLayout clicks = new LinearLayout(this);
        clicks.setOrientation(LinearLayout.HORIZONTAL);
        Button left = button("↖   Left click", false);
        Button right = button("↗   Right click", false);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(48), 1);
        half.rightMargin = dp(5);
        clicks.addView(left, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, dp(48), 1);
        half2.leftMargin = dp(5);
        clicks.addView(right, half2);
        content.addView(clicks);
        left.setOnClickListener(v -> action("click", json("button", "left")));
        right.setOnClickListener(v -> action("click", json("button", "right")));

        addTop(content, label("KEYBOARD", 10, ACCENT, true), 22);
        LinearLayout quick = new LinearLayout(this);
        quick.setGravity(Gravity.CENTER_VERTICAL);
        String[][] quickKeys = {{"Esc", "Escape"}, {"Tab", "Tab"}, {"⌫", "Backspace"}, {"↵", "Enter"}};
        for (String[] key : quickKeys) {
            Button item = smallButton(key[0]);
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(0, dp(40), 1);
            itemParams.rightMargin = dp(5);
            quick.addView(item, itemParams);
            item.setOnClickListener(v -> sendKey(key[1]));
        }
        addTop(content, quick, 8);

        LinearLayout modes=new LinearLayout(this);
        Button live=button("Live keys",true);
        Button compose=button("Compose",false);
        modes.addView(live,new LinearLayout.LayoutParams(0,dp(44),1));
        modes.addView(compose,new LinearLayout.LayoutParams(0,dp(44),1));
        addTop(content,modes,10);
        LinearLayout keys=new LinearLayout(this), nativeBox=new LinearLayout(this);
        keys.setOrientation(LinearLayout.VERTICAL);
        nativeBox.setOrientation(LinearLayout.VERTICAL);
        addTop(content,keys,6);
        addTop(content,nativeBox,6);
        buildKeys(keys,false,false);
        buildCompose(nativeBox);
        nativeBox.setVisibility(View.GONE);
        live.setOnClickListener(v->{
            getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(editor.getWindowToken(),0);
            editor.clearFocus();
            nativeBox.setVisibility(View.GONE);
            keys.setVisibility(View.VISIBLE);
            selectMode(live,compose);
        });
        compose.setOnClickListener(v->{
            keys.setVisibility(View.GONE);
            nativeBox.setVisibility(View.VISIBLE);
            selectMode(compose,live);
            editor.requestFocus();
            editor.post(()->getSystemService(android.view.inputmethod.InputMethodManager.class)
                .showSoftInput(editor,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT));
        });
    }

    private void selectMode(Button active,Button inactive){
        active.setBackground(tintDrawable(ACCENT,ACCENT,8));
        active.setTextColor(BG);
        inactive.setBackground(tintDrawable(PANEL,LINE,8));
        inactive.setTextColor(INK);
    }

    private void keyButton(LinearLayout row,String caption,float weight,Runnable press){
        Button key=button(caption,false);
        key.setMinWidth(0);
        key.setMinimumWidth(0);
        key.setPadding(0,0,0,0);
        key.setTextSize(caption.length()>1?12:16);
        key.setOnClickListener(v->{
            if(!online){
                Toast.makeText(this,"Connect or resume Sofa to type",Toast.LENGTH_SHORT).show();
                return;
            }
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            press.run();
        });
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(46),weight);
        params.setMargins(dp(1),dp(2),dp(1),dp(2));
        row.addView(key,params);
    }

    private void buildKeys(LinearLayout keys,boolean shift,boolean symbols){
        keys.removeAllViews();
        String[] rows=symbols ? new String[]{"1234567890","!@#$%^&*()","-_=+[]{}<>","\\|/;:'\"\u0060~?"}
            : new String[]{"1234567890","qwertyuiop","asdfghjkl","zxcvbnm,."};
        for(String letters:rows){
            LinearLayout row=new LinearLayout(this);
            keys.addView(row);
            for(char ch:letters.toCharArray()){
                String value=String.valueOf(shift?Character.toUpperCase(ch):ch);
                keyButton(row,value,1,()->{
                    action("type",json("text",value));
                    if(shift)buildKeys(keys,false,false);
                });
            }
        }
        LinearLayout bottom=new LinearLayout(this);
        keys.addView(bottom);
        keyButton(bottom,symbols?"abc":"#+=",1.3f,()->buildKeys(keys,false,!symbols));
        if(!symbols)keyButton(bottom,shift?"SHIFT":"shift",1.4f,()->buildKeys(keys,!shift,false));
        keyButton(bottom,"space",3,()->sendKey("Space"));
        keyButton(bottom,"\u232b",1.4f,()->sendKey("Backspace"));
        keyButton(bottom,"\u21b5",1.4f,()->sendKey("Enter"));
        LinearLayout arrows=new LinearLayout(this);
        keys.addView(arrows);
        String[] names={"ArrowLeft","ArrowUp","ArrowDown","ArrowRight","Delete"};
        String[] labels={"\u2190","\u2191","\u2193","\u2192","del"};
        for(int i=0;i<names.length;i++){
            String name=names[i];
            keyButton(arrows,labels[i],1,()->sendKey(name));
        }
    }

    private void buildCompose(LinearLayout content){
        EditText text = field("Tap here to open your keyboard", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editor=text;
        text.setSingleLine(false);
        text.setText(draft);
        text.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(350)});
        text.setMinLines(2);
        text.setMaxLines(4);
        text.setGravity(Gravity.TOP | Gravity.START);
        text.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        addTop(content, text, 8);
        TextView counter=label(text.length()+" / 350",11,MUTED,false);
        counter.setGravity(Gravity.END);
        addTop(content,counter,3);
        text.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){counter.setText(s.length()+" / 350");}
            public void afterTextChanged(android.text.Editable s){}
        });
        Button send = button("Send to computer", true);
        addTop(content, send, 8);
        send.setOnClickListener(v -> {
            String value = text.getText().toString();
            if (value.isEmpty()) return;
            JSONObject data = new JSONObject();
            try { data.put("text", value); } catch (Exception ignored) { return; }
            send.setEnabled(false);
            action("type", data, success -> {
                send.setEnabled(true);
                if (success && value.equals(text.getText().toString())) text.setText("");
            });
        });
        TextView footnote = label("Tap the field to use Android’s keyboard, then send the text to your PC.", 10, MUTED, false);
        addTop(content, footnote, 9);
    }

    private TextView label(String text, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(view.getTypeface(), android.graphics.Typeface.BOLD);
        return view;
    }

    private void addTop(LinearLayout parent, View child, int marginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(marginDp);
        parent.addView(child, params);
    }

    private EditText field(String hint, int inputType) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setTextSize(15);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setHint(hint);
        field.setInputType(inputType);
        field.setPadding(dp(14), dp(11), dp(14), dp(11));
        field.setBackground(tintDrawable(PANEL, LINE, 9));
        return field;
    }

    private android.graphics.drawable.Drawable tintDrawable(int fill, int stroke, int radius) {
        android.graphics.drawable.GradientDrawable drawable = new android.graphics.drawable.GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private Button button(String text, boolean primary) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setTextColor(primary ? BG : INK);
        button.setBackground(tintDrawable(primary ? ACCENT : PANEL, primary ? ACCENT : LINE, 8));
        return button;
    }

    private Button smallButton(String text) {
        Button button = button(text, false);
        button.setTextSize(11);
        return button;
    }

    private void requireLanAccess(Runnable next) {
        requireLanAccess(next, null);
    }

    private void requireLanAccess(Runnable next, Runnable denied) {
        if (Build.VERSION.SDK_INT < 37 || checkSelfPermission(LAN_PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            next.run();
            return;
        }
        afterLanGrant = next;
        afterLanDenied = denied;
        requestPermissions(new String[]{LAN_PERMISSION}, REQUEST_LAN);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQUEST_LAN) return;
        Runnable next = afterLanGrant;
        Runnable denied = afterLanDenied;
        afterLanGrant = null;
        afterLanDenied = null;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED && next != null) next.run();
        else {
            if (denied != null) denied.run();
            Toast.makeText(this, "Sofa needs local network access to reach your computer.", Toast.LENGTH_LONG).show();
        }
    }

    private String normalizeHost(String value) {
        String ip=value.trim().replaceFirst("^https?://","").replaceFirst("/$","").replaceFirst(":8765$","");
        if(ip.matches("(10|192\\.168|172\\.(1[6-9]|2[0-9]|3[01]))\\..*") && ip.split("\\.",-1).length==4){
            for(String part:ip.split("\\.")) if(!part.matches("0|[1-9][0-9]{0,2}")||Integer.parseInt(part)>255)
                throw new IllegalArgumentException("Invalid IP address");
            return "https://"+ip+":8765";
        }
        throw new IllegalArgumentException("Enter the private IPv4 address shown by Sofa");
    }

    private void connect(String address, String pin, Button button) {
        final String base;
        try { base = normalizeHost(address); }
        catch (IllegalArgumentException error) { Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show(); return; }
        if (pin.length() != 6) { Toast.makeText(this, "Enter the six digit PIN shown on your computer.", Toast.LENGTH_SHORT).show(); return; }
        button.setEnabled(false);
        confirmPC(base,pin,button);
    }

    private void pairVerified(String base,String pin,Button button,String fingerprint){
        try {factory=pinned(fingerprint,null);} catch(Exception e){return;}
        button.setEnabled(false);
        JSONObject data = new JSONObject();
        try { data.put("pin", pin); } catch (Exception ignored) { button.setEnabled(true); return; }
        try{data.put("remember",true).put("name",Build.MODEL);}catch(Exception ignored){}
        request(base, "/api/pair", null, data, (result, error) -> {
            button.setEnabled(true);
            if (error != null) { Toast.makeText(this, error, Toast.LENGTH_LONG).show(); return; }
            host = base;
            token = result.optString("token", "");
            stopSearch();
            try{
                if(!result.optBoolean("remembered") || token.isEmpty())throw new IllegalStateException();
                prefs.edit().putString("fingerprint",fingerprint).putString("host",host)
                    .putString("trusted",PhoneKey.seal(token)).apply();
            }catch(Exception e){
                disconnect();
                Toast.makeText(this,"Could not save trust. Check the Windows host is 1.3.",Toast.LENGTH_LONG).show();
                return;
            }
            online=true;
            showScreen();
            main.removeCallbacks(heartbeat);
            heartbeat.run();
        });
    }

    private interface Reply { void complete(JSONObject result, String error); }

    private void request(String base, String path, String auth, JSONObject body, Reply reply) {
        final SSLSocketFactory sockets=factory;
        final long queued=android.os.SystemClock.elapsedRealtime();
        network.execute(() -> {
            if(auth!=null && !path.endsWith("/disconnect") && (!auth.equals(token) ||
                android.os.SystemClock.elapsedRealtime()-queued>900)){
                main.post(()->reply.complete(new JSONObject(),"Input expired"));
                return;
            }
            HttpURLConnection connection = null;
            try {
                HttpsURLConnection secure=(HttpsURLConnection)new URL(base+path).openConnection(java.net.Proxy.NO_PROXY);
                secure.setSSLSocketFactory(sockets);
                secure.setInstanceFollowRedirects(false);
                connection=secure;
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(3000);
                connection.setReadTimeout(5000);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                if (auth != null && !auth.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + auth);
                connection.setDoOutput(true);
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = connection.getOutputStream()) { output.write(bytes); }
                int code = connection.getResponseCode();
                InputStream stream = code < 400 ? connection.getInputStream() : connection.getErrorStream();
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                if (stream != null) {
                    try (InputStream input = stream) {
                        byte[] chunk = new byte[1024];
                        int count;
                        while ((count = input.read(chunk)) >= 0) buffer.write(chunk, 0, count);
                    }
                }
                JSONObject result = new JSONObject(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
                if (code >= 400) throw new IllegalStateException(result.optString("error", "Request failed (" + code + ")"));
                main.post(() -> reply.complete(result, null));
            } catch (Exception error) {
                String message = error instanceof SSLHandshakeException ? "Looking for your paired PC." : error instanceof IllegalStateException ? error.getMessage() : "Can’t reach Sofa. Check the address and that Sofa is running.";
                main.post(() -> reply.complete(new JSONObject(), message));
            } finally {
                // Fully consumed response streams return sockets to the HTTPS pool.
            }
        });
    }

    private interface ActionResult { void complete(boolean success); }

    private void action(String endpoint, JSONObject body) {
        action(endpoint, body, null);
    }

    private void action(String endpoint, JSONObject body, ActionResult done) {
        if (token.isEmpty()) { if (done != null) done.complete(false); return; }
        if(!online && !endpoint.equals("ping")){
            if(done!=null)done.complete(false);
            return;
        }
        String session=token, target=host;
        requireLanAccess(() -> request(target, "/api/" + endpoint, token, body, (result, error) -> {
            if (done != null) done.complete(error == null);
            if(!session.equals(token)||isDestroyed()||!target.equals(host)||!foreground)return;
            if (error == null) {
                stopSearch();
                if(!host.equals(prefs.getString("host","")))prefs.edit().putString("host",host).apply();
                online=!result.optBoolean("paused",false);
                status.setText(online?"CONNECTED":"PAUSED");
                status.setTextColor(online?ACCENT:MUTED);
                return;
            }
            if(error.equals("Input expired")){
                if(endpoint.equals("type")||endpoint.equals("key"))
                    Toast.makeText(this,"Connection slow. Some keys were missed.",Toast.LENGTH_SHORT).show();
                return;
            }
            online=false;
            status.setText("RECONNECTING");
            if(endpoint.equals("ping"))findPC();
            if(!endpoint.equals("ping")) Toast.makeText(this,error,Toast.LENGTH_SHORT).show();
            if (error.startsWith("Pair Sofa again")) {
                if(editor!=null) draft=editor.getText().toString();
                token = "";
                prefs.edit().remove("trusted").remove("fingerprint").apply();
                stopSearch();
                showScreen();
                findPC();
            }
        }), () -> { if (done != null) done.complete(false); });
    }

    private void sendKey(String key) {
        action("key", json("key", key));
    }

    private JSONObject json(String key, Object value) {
        JSONObject data = new JSONObject();
        try { data.put(key, value); } catch (Exception ignored) { }
        return data;
    }

    private void disconnect() {
        main.removeCallbacks(heartbeat);
        online=false;
        draft="";
        pendingX=pendingY=wheel=0;
        String oldHost = host, oldToken = token;
        token = "";
        stopSearch();
        prefs.edit().remove("trusted").remove("fingerprint").apply();
        JSONObject body = new JSONObject();
        request(oldHost, "/api/disconnect", oldToken, body, (result, error) -> { });
        showScreen();
        findPC();
    }

    private void motion(int x,int y,int scroll){
        if(!online)return;
        lastMotion=android.os.SystemClock.elapsedRealtime();
        pendingX+=x; pendingY+=y; wheel+=scroll;
        flushMotion();
    }
    private void flushMotion(){
        if(moving)return;
        if(!online || android.os.SystemClock.elapsedRealtime()-lastMotion>160){
            pendingX=pendingY=wheel=0; return;
        }
        if((pendingX|pendingY|wheel)==0)return;
        boolean scroll=wheel!=0;
        JSONObject data;
        if(scroll){
            data=json("amount",Math.max(-3,Math.min(3,wheel))); wheel=0;
        }else{
            data=json("dx",Math.max(-600,Math.min(600,pendingX)));
            try{data.put("dy",Math.max(-600,Math.min(600,pendingY)));}catch(Exception ignored){}
            pendingX=pendingY=0;
        }
        moving=true;
        action(scroll?"scroll":"move",data,ok->{moving=false;if(ok)main.post(this::flushMotion);
            else pendingX=pendingY=wheel=0;});
    }

    private final class TouchPad extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float lastX, lastY;
        private boolean moved;
        private boolean multi;

        TouchPad(Context context) {
            super(context);
            setBackground(tintDrawable(PANEL, LINE, 12));
            setFocusable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            paint.setColor(0x14ffffff);
            canvas.drawLine(cx, dp(30), cx, getHeight() - dp(30), paint);
            canvas.drawLine(dp(30), cy, getWidth() - dp(30), cy, paint);
            paint.setColor(ACCENT);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.5f));
            canvas.drawCircle(cx, cy - dp(9), dp(10), paint);
            canvas.drawLine(cx, cy + dp(1), cx, cy + dp(16), paint);
            canvas.drawLine(cx - dp(7), cy + dp(9), cx + dp(7), cy + dp(9), paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(MUTED);
            paint.setTextSize(dp(10));
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("DRAG TO MOVE  ·  TWO FINGERS TO SCROLL", cx, getHeight() - dp(18), paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int count = event.getPointerCount();
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                getParent().requestDisallowInterceptTouchEvent(true);
                lastX = event.getX(); lastY = event.getY(); moved = false; multi = false;
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
                multi = true;
                lastY = averageY(event);
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                if (count > 1) {
                    multi = true;
                    float y = averageY(event), delta = lastY - y;
                    if (Math.abs(delta) >= dp(18)) {
                        JSONObject data = new JSONObject();
                        try { data.put("amount", delta > 0 ? Math.max(1, Math.min(3, (int) (delta / dp(18)))) : Math.min(-1, Math.max(-3, (int) (delta / dp(18))))); }
                        catch (Exception ignored) { return true; }
                        motion(0,0,data.optInt("amount"));
                        lastY = y;
                    }
                } else if (!multi) {
                    float x = event.getX(), y = event.getY();
                    int dx = Math.round((x - lastX) * 1.7f), dy = Math.round((y - lastY) * 1.7f);
                    if (dx != 0 || dy != 0) {
                        moved = true;
                        motion(dx,dy,0);
                    }
                    lastX = x; lastY = y;
                }
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                getParent().requestDisallowInterceptTouchEvent(false);
                if (!moved && !multi) action("click", json("button", "left"));
                performClick();
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {getParent().requestDisallowInterceptTouchEvent(false); return true;}
            return true;
        }

        private float averageY(MotionEvent event) {
            float sum = 0;
            for (int i = 0; i < event.getPointerCount(); i++) sum += event.getY(i);
            return sum / event.getPointerCount();
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }
    }
}
