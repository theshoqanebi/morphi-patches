package com.theshoqanebi.morphi.agent;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

/** Lets Data Explorer, and nothing else, start the agent without opening the app. */
public final class WakeActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setResult(RESULT_CANCELED);
        try {
            if (Build.VERSION.SDK_INT >= 29 && isFromDataExplorer()) {
                Intent intent = getIntent();
                int port = intent.getIntExtra("morphi.port", 0);
                String id = intent.getStringExtra("morphi.ticketId");
                String secret = intent.getStringExtra("morphi.ticketSecret");
                if (port >= 1024 && port <= 65535 && id != null && secret != null
                        && secret.length() >= 32) {
                    WokenAgent.start(getApplicationContext(), port, new Ticket(id, secret));
                    setResult(RESULT_OK);
                }
            } else {
                Log.w(AgentProvider.TAG, "Refused to start for " + getCallingPackage());
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            Log.w(AgentProvider.TAG, "Refused to start", e);
        }
        finish();
    }

    private boolean isFromDataExplorer() throws PackageManager.NameNotFoundException {
        // With this flag an app that Data Explorer started could pass its own
        // intent on, and Data Explorer would be reported as the caller.
        if ((getIntent().getFlags() & Intent.FLAG_ACTIVITY_FORWARD_RESULT) != 0) return false;
        String expected = Settings.read(this).explorerCertificate;
        if (expected == null || !expected.matches("[0-9a-f]{64}")) return false;
        if (!Settings.EXPLORER_PACKAGE.equals(getCallingPackage())) return false;
        byte[] certificate = new byte[32];
        for (int i = 0; i < certificate.length; i++) {
            certificate[i] = (byte) Integer.parseInt(expected.substring(2 * i, 2 * i + 2), 16);
        }
        return getPackageManager()
                .hasSigningCertificate(
                        Settings.EXPLORER_PACKAGE, certificate, PackageManager.CERT_INPUT_SHA256);
    }
}
