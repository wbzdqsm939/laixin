/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.components.ui.permission

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * 创建并记住权限状态
 *
 * @param permissions 权限信息集合
 * @return PermissionState 权限状态管理对象
 *
 * 使用示例:
 * ```
 * val permissionState = rememberPermissionState(
 *     permissions = setOf(
 *         PermissionInfo(
 *             permission = Manifest.permission.CAMERA,
 *             usage = { Text("需要相机权限来拍照") },
 *             required = true
 *         ),
 *         PermissionInfo(
 *             permission = Manifest.permission.RECORD_AUDIO,
 *             usage = { Text("需要录音权限来录制视频") },
 *             required = false
 *         )
 *     )
 * )
 *
 * // 请求权限
 * Button(onClick = { permissionState.requestPermissions() }) {
 *     Text("请求权限")
 * }
 *
 * // 检查权限状态
 * if (permissionState.allRequiredPermissionsGranted) {
 *     Text("所有必需权限已授权")
 * }
 * ```
 */
@Composable
fun rememberPermissionState(
    permissions: Set<PermissionInfo>,
    onResult: (Map<String, Boolean>) -> Unit = {},
): PermissionState {
    // Dialog / ModalBottomSheet 的 LocalContext 常常是 ContextThemeWrapper。
    // 只从宿主取 Activity；没有宿主时不注册也不申请权限（例如静态预览）。
    val context = LocalContext.current
    val registry = LocalActivityResultRegistryOwner.current
    val activity = LocalActivity.current as? ComponentActivity ?: registry as? ComponentActivity
    val permissionState = remember(permissions, context, activity, registry) {
        PermissionState(permissions, context, activity)
    }
    if (activity == null || registry == null) return permissionState
    val currentResult = rememberUpdatedState(onResult)

    // 多个权限请求启动器
    val multiplePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        permissionState.handlePermissionResult(results)
        currentResult.value(results)
    }

    // 单个权限请求启动器
    val singlePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        // ON_START / ON_RESUME 可能已经刷新过 deniedPermissions，不能由它反推单项请求。
        val permission = permissionState.takeRequestedPermission() ?: permissions.singleOrNull()?.permission
        if (permission != null) {
            permissionState.handleSinglePermissionResult(permission, granted)
            currentResult.value(mapOf(permission to granted))
        }
    }

    // 设置启动器
    LaunchedEffect(permissionState, multiplePermissionLauncher, singlePermissionLauncher) {
        permissionState.setPermissionLaunchers(multiplePermissionLauncher, singlePermissionLauncher)
    }

    // 监听生命周期变化，更新权限状态
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, permissionState) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    // 应用从后台回到前台时强制刷新权限状态
                    // 这里使用 refreshPermissionStates 来处理用户可能在设置中修改的权限
                    permissionState.refreshPermissionStates()
                }

                Lifecycle.Event.ON_RESUME -> {
                    // 恢复时也刷新一次，确保状态最新
                    permissionState.refreshPermissionStates()
                }

                else -> {}
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // 初始化时更新权限状态
    LaunchedEffect(permissionState) {
        permissionState.updatePermissionStates()
    }

    return permissionState
}

/**
 * 创建并记住单个权限状态
 *
 * @param permission 权限字符串
 * @param usage 权限使用说明
 * @param required 是否为必需权限
 * @return PermissionState 权限状态管理对象
 */
@Composable
fun rememberPermissionState(
    permission: String,
    displayName: @Composable () -> Unit,
    usage: @Composable () -> Unit,
    required: Boolean = false
): PermissionState {
    return rememberPermissionState(
        permissions = setOf(
            PermissionInfo(
                permission = permission,
                displayName = displayName,
                usage = usage,
                required = required,
            )
        )
    )
}

@Composable
fun rememberPermissionState(
    info: PermissionInfo
): PermissionState {
    return rememberPermissionState(
        permissions = setOf(info)
    )
}
