package org.telegram.ui;

import android.Manifest;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.voip.VoIPPreNotificationService;
import org.telegram.messenger.voip.VoIPService;
import org.telegram.ui.Components.voip.VoIPHelper;

import java.util.ArrayList;

@TargetApi(23)
public class VoIPPermissionActivity extends Activity {
	private Intent callIntent;

	private boolean matchesPendingCall() {
		VoIPService service = VoIPService.getSharedInstance();
		return service != null ? service.matchesNotificationCall(callIntent) && service.isIncomingCallPending()
				: VoIPPreNotificationService.matchesNotificationCall(callIntent);
	}

	private void answerPendingCall() {
		if (!matchesPendingCall()) {
			finish();
			return;
		}
		VoIPPreNotificationService.answer(this, callIntent);
		finish();
		startActivity(new Intent(this, LaunchActivity.class).setAction("voip")
				.putExtra("currentAccount", callIntent.getIntExtra("currentAccount", 0)));
	}

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		callIntent = getIntent();
		if (!matchesPendingCall()) {
			finish();
			return;
		}

		final VoIPService service = VoIPService.getSharedInstance();
		final boolean isVideoCall = service != null ?
			service.privateCall != null && service.privateCall.video :
			VoIPPreNotificationService.isVideo();

		ArrayList<String> permissions = new ArrayList<>();
		if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
			permissions.add(Manifest.permission.RECORD_AUDIO);
		}
		if (isVideoCall && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
			permissions.add(Manifest.permission.CAMERA);
		}
		if (!permissions.isEmpty()) {
			try {
				requestPermissions(permissions.toArray(new String[0]), isVideoCall ? 102 : 101);
			} catch (Exception e) {
				FileLog.e(e);
				finish();
			}
		} else {
			// A grant may have arrived between the notification tap and launch.
			answerPendingCall();
		}
	}

	@Override
	public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
		if (requestCode == 101 || requestCode == 102) {
			// Never answer/decline a newer call after an old permission dialog.
			if (!matchesPendingCall()) {
				finish();
				return;
			}
			boolean allGranted = true;
			for (int a = 0; a < grantResults.length; a++) {
				if (grantResults[a] != PackageManager.PERMISSION_GRANTED) {
					allGranted = false;
					break;
				}
			}
			if (grantResults.length > 0 && allGranted) {
				answerPendingCall();
			} else {
				boolean permanentlyDenied = false;
				for (int a = 0; a < grantResults.length && a < permissions.length; a++) {
					if (grantResults[a] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(permissions[a])) {
						permanentlyDenied = true;
					}
				}
				if (permanentlyDenied) {
					if (VoIPService.getSharedInstance() != null) {
						VoIPService.getSharedInstance().declineIncomingCall();
					} else {
						VoIPPreNotificationService.decline(this, VoIPService.DISCARD_REASON_HANGUP);
					}
					VoIPHelper.permissionDenied(this, this::finish, requestCode);
				} else {
					finish();
				}
			}
		}
	}
}
