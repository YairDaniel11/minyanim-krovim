package com.btbridge.app;
import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
public class Approve extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setResult(RESULT_CANCELED);
        if (getCallingPackage() == null) { android.util.Log.i("FAKE", "no caller"); finish(); return; }
        android.util.Log.i("FAKE", "asked by " + getCallingPackage());
        Button x = new Button(this);
        x.setText("APPROVE_ME");
        x.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            Mode.p(Approve.this).edit().putBoolean("ok", true).commit();
            Fake.tell(Approve.this);
            setResult(RESULT_OK);
            finish();
        } });
        setContentView(x);
    }
}
