package xyz.midoriai.radio.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import xyz.midoriai.radio.R
import xyz.midoriai.radio.cast.isRadioCastAvailable

@Composable
internal fun RadioCastButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val supported = remember(context) { isRadioCastAvailable(context) }
    if (!supported) return

    var hasPermission by remember(context) {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var openAfterPermission by remember { mutableStateOf(false) }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
        if (it) {
            openAfterPermission = true
        } else {
            Toast.makeText(context, R.string.radio_cast_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    if (!hasPermission) {
        IconButton(
            modifier = modifier,
            onClick = { requestPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) },
        ) {
            Icon(Icons.Filled.Cast, contentDescription = stringResource(R.string.radio_cast))
        }
        return
    }

    AndroidView(
        modifier = modifier.size(48.dp),
        factory = { activity ->
            MediaRouteButton(activity).apply {
                CastButtonFactory.setUpMediaRouteButton(activity, ContextCompat.getMainExecutor(activity), this)
                    .addOnSuccessListener {
                        if (openAfterPermission && isAttachedToWindow) {
                            openAfterPermission = false
                            performClick()
                        }
                    }
            }
        },
    )
}
