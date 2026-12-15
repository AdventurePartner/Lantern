package org.lantern.feature

import net.minecraft.client.Minecraft
import org.lantern.action.PlayerActionInput
import org.lantern.action.PlayerActionStore
import org.lantern.anim.AnimClient
import org.lantern.animation.AnimationHost
import org.lantern.camera.control.CameraPortVanilla
import org.lantern.core.bind.BindStore
import org.lantern.core.camera.CameraControl
import org.lantern.core.input.InputLockStore
import org.lantern.internal.network.NetworkParser
import org.lantern.uix.script.ScriptRuntime

/**
 * Fabric 1.21.1 / NeoForge 1.21.1 / Forge 1.20.1 共用的可选能力注册：把 NetworkParser 的
 * 平台钩子接到 common-core 的状态机上。NeoForge 1.21.10 / 1.21.11 在各自的 LanternNeoForge 里自己接
 * （本包被它们排除），两边接的是同一批 common-core 对象。
 * 三个平台的收包处理都已调度到主线程，这里的处理器直接同步执行
 */
object FeatureHooks {

    /** @param frameSender 发送一个已编码的 lantern:main C2S 帧（服务端没注册通道时返回 false） */
    fun register(frameSender: (ByteArray) -> Boolean) {
        // C2S 4 界面脚本 server.send；C2S 5/6/7 动作起播、请求与播完
        NetworkParser.uiScriptSender = frameSender
        NetworkParser.frameSender = frameSender
        // packet 25 ~ 30 动画定义、参数、触发器、动作播放与控制、调试叠层
        NetworkParser.animationHandler = AnimClient::handle
        // packet 18 相机（shoulder 由 NetworkParser 直写 ShoulderCameraState，其余演出指令到这里）
        CameraControl.port = CameraPortVanilla
        NetworkParser.cameraActionHandler = CameraControl::handle
        // packet 20 载体绑定
        NetworkParser.entityBindHandler = BindStore::handle
        // packet 21 输入锁：写表必须与并集缓存重算同线程，收包线程非主线程时调度过去
        NetworkParser.inputLockHandler = { obj ->
            val client = Minecraft.getInstance()
            if (client.isSameThread) {
                InputLockStore.handle(obj)
            } else {
                client.execute { InputLockStore.handle(obj) }
            }
        }
    }

    /**
     * 每客户端 tick（不受 GuiCanvas 打开与否影响）：第一人称下本地玩家的动画驱动、
     * 翻滚位移，动作按键轮询（界面打开时它自己跳过），以及界面脚本的定时器与 tick 回调
     */
    fun onClientTick(client: Minecraft) {
        AnimationHost.tickLocalPlayer()
        PlayerActionStore.tickDash()
        PlayerActionInput.poll(client, client.window.window)
        ScriptRuntime.tick()
        org.lantern.internal.asset.AssetSync.checkFonts()
    }

    fun onDisconnect() {
        PlayerActionInput.clear()
    }
}
