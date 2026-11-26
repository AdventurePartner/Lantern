package org.lantern.core.animgraph.runtime

import java.util.UUID
import org.lantern.core.animgraph.clip.Clip
import org.lantern.core.animgraph.def.ActionDef
import org.lantern.core.animgraph.def.EventDef
import org.lantern.core.animgraph.def.MotionDef

/**
 * 运行时对平台的需求。common-core 不碰 Minecraft：剪辑从哪读、音效粒子怎么放、
 * 位移怎么施加、消息怎么发，都由各端实现
 */
interface AnimHost {

    /** 读动画库（平台缓存）；库不存在返回 null */
    fun clips(library: String): Map<String, Clip>?

    /** 表现事件：音效 / 粒子 / 相机（脚本事件由运行时自己执行，不经过这里） */
    fun cosmeticEvent(entity: UUID, event: EventDef, locatorPose: Map<String, FloatArray>?) {}

    /** 剪辑自带的打点（sound_effects / particle_effects） */
    fun clipEvent(entity: UUID, kind: org.lantern.core.animgraph.clip.ClipEvent.Kind, effect: String, locator: String?) {}

    /** 本地玩家：开始位移（翻滚冲刺）；[direction] 为八方向名 */
    fun startMotion(entity: UUID, motion: MotionDef, direction: String, clipLength: Float) {}

    /** 本地玩家：停止位移（动作被打断/回滚） */
    fun stopMotion(entity: UUID) {}

    /** 本地玩家：预测性输入锁（服务端也会锁，这里只是让手感即时） */
    fun predictLock(entity: UUID, kind: String, seconds: Float) {}

    /** 发起者：predicted 动作已在本地起播，上报服务端（带剪辑长度：服务端按百分比计时要用） */
    fun reportStart(entity: UUID, action: ActionDef, step: Int, variant: String, instance: Long, clipLength: Float) {}

    /** 发起者：confirmed 动作请求服务端放行 */
    fun requestStart(entity: UUID, action: ActionDef, variant: String) {}

    /** 动作播完（发起者或负责回报的客户端上报，服务端据此计时与接续） */
    fun reportFinish(entity: UUID, instance: Long, clipLength: Float) {}

    /** 剪辑缺失（每个 剪辑+库 只报一次，进调试叠层与日志） */
    fun missingClip(entity: UUID, library: String?, clip: String) {}
}
