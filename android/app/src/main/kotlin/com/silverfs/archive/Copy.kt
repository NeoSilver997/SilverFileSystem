package com.silverfs.archive

import kotlin.text.Regex

/**
 * zh-HK copy deck (spec §12.7). An optional res/copy.json can override entries
 * without recompiling; fallback = built-in deck, then the key itself.
 */
object Copy {
    private val builtIn: Map<String, String> = mapOf(
        "app.name" to "SilverFS Shrink",
        // §12.7 copy deck (verbatim)
        "onboarding.role.title" to "慳手机空间",
        "onboarding.role.body" to "相片请先用其他 App 上传到服务器；本 App 喺手机压缩，释放空间。服务器唔会再压。",
        "onboarding.lookup.body" to "先用文件名找库内文件，再用哈希核对；确认已备份先缩小本机 copy。",
        "onboarding.motion.body" to "人物会喺本机分开储存照片同短片；其他类别只保留压缩照片。",
        "main.cta" to "选择照片本机压缩",
        "preview.motion.split" to "将喺本机另存动态短片（唔再压缩）",
        "preview.motion.strip" to "会移除动态短片，只留压缩照片",
        "queue.compressing" to "本机压缩中",
        "queue.replacing" to "覆写本机文件",
        "status.not_in_library" to "未在库（唔小）",
        "status.already_shrunk" to "本机已压缩，已跳过",
        "status.hash_mismatch" to "同名但内容唔同",
        "conflict.not_found" to "Server 未有该照片，请先用备份 App 上传",
        "settings.mode.replace" to "覆写本机原文件",
        "settings.mode.archive" to "写入 Archive / 类型 / 月份文件夹",
        "settings.original.keep" to "保留原文件",
        "settings.original.delete" to "核后删除原文件",
        "settings.original.bak" to "原文件先移去备份再删",
        "settings.note.no_server_recompress" to "压缩只喺手机进行；Server 只负责查库",
        "settings.wifi_only" to "只在 Wi‑Fi 查库",
        // §12.2 screen copy
        "onboarding.lookup.title" to "先查库再缩",
        "onboarding.motion.title" to "人物动态照片",
        "onboarding.cta.start" to "开始设置",
        "onboarding.cta.next" to "继续",
        "main.done" to "已完成",
        "main.banner" to "未在库请先用备份 App 上传；本 App 唔上传原文件、亦唔喺服务器压缩",
        "main.cta.today" to "处理今日相机照片",
        "main.today" to "今日摘要",
        "main.pending" to "待缩",
        "main.pending_compress" to "待压缩（已搬去 Archive）",
        "main.saved" to "已小",
        "main.not_in_library" to "未在库",
        "main.skipped" to "已跳过",
        "main.error" to "失败",
        "main.motion" to "人物短片",
        "mode.archive" to "模式：Archive/类型/月",
        "queue.title" to "本机队列",
        "queue.lookup" to "查库中",
        "queue.archiving" to "写入 Archive 中",
        "pipe.heic_fail" to "HEIC 解码失败（原保留）",
        "queue.done" to "完成",
        "queue.skipped" to "已跳过",
        "queue.error" to "错误",
        "conflict.disambiguation" to "同名多结果，选择路径",
        "settings.title" to "设置",
        "settings.archive_root" to "Archive 根目录",
        "settings.archive_pick" to "选择 Archive 文件夹",
        "settings.archive_default" to "改回 Pictures/SilverFS_Archive",
        "settings.quality" to "质量覆盖：92 / 80 / 60 / 75",
        "settings.quality_apply" to "Apply 质量覆盖",
        "settings.quality_range" to "覆盖范围 40-100",
        "settings.motion" to "人物本机分开存短片（默认 ON）",
        "settings.privacy" to "隐私：GPS / EXIF（会写 origMd5 入 UserComment）",
        "settings.about" to "关于：压缩仅喺本机；Server 唔再压",
        "settings.logout" to "登出",
        "settings.device_id" to "设备 ID",
        "settings.wifi_only_note" to "只在 Wi‑Fi 查库 / 标记",
        // §12.4 empty / error states
        "empty.queue" to "暂无本机压缩任务",
        "empty.today" to "今日没有新的相机照片",
        "empty.not_in_library" to "请先用备份 App 上传；本 App 唔会小未备份文件",
        "empty.all_shrunk" to "所选本机文件已压缩",
        "error.hash_mismatch" to "文件名同但内容唔同，已跳过（本机未改）",
        "error.motion_failed" to "图已小，短片另存失败",
        "nav.shrink" to "缩",
        "nav.gallery" to "图库",
        "gallery.title" to "本机图库",
        "gallery.filter.cat" to "类别",
        "gallery.filter.status" to "备份状态",
        "gallery.sort" to "排序",
        "gallery.cat.all" to "全部",
        "gallery.cat.person" to "人物",
        "gallery.cat.food" to "食物",
        "gallery.cat.receipt" to "收据",
        "gallery.cat.other" to "其他",
        "gallery.cat.video" to "影片",
        "gallery.status.all" to "全部状态",
        "gallery.status.matched" to "已备份/已缩",
        "gallery.status.not" to "未在库",
        "gallery.status.pending" to "待处理",
        "gallery.status.unchecked" to "未查库",
        "gallery.sort.date" to "日期",
        "gallery.sort.size" to "大小",
        "gallery.sort.name" to "文件名",
        "gallery.count" to "显示",
        "gallery.select_all" to "全选可见",
        "gallery.clear_sel" to "清除选择",
        "gallery.compress_sel" to "压缩所选",
        "gallery.empty" to "没有符合筛选的媒体",
        "gallery.loading" to "载入图库中…",
        "gallery.meta" to "项",
        "main.cta.gallery" to "浏览图库（筛选/排序）",
        "nav.queue" to "队列",
        "nav.settings" to "设置",
        "nav.log" to "失败 log",
        // login / permission
        "login.title" to "登入 SilverFS",
        "login.url.hint" to "Emulator 用 http://10.0.2.2:4001；真機／外網用 https://medialib2.tcghk.trade",
        "login.err_hint" to "localhost 喺 emulator 唔通；用 10.0.2.2:4001 或公開 HTTPS。密碼唔會顯示。",
        "login.test" to "測試連線",
        "login.test_ok" to "連線正常",
        "conflict.detail" to "详情",
        "picker.empty" to "没有可选的照片",
        "nav.back" to "返回",
        "a11y.motion.split" to "动态照片，将在本机分开储存短片",
        "a11y.motion.strip" to "只保留静态图",
        "settings.mode.move" to "先搬去 Archive 再压缩",
        "login.remember" to "記住密碼（安全儲存）",
        "login.cta" to "登入",
        "login.not_logged_in" to "請先登入以便查庫",
        "login.cta.goto" to "去登入",
        "login.log_cta" to "睇 fail log",
        "log.title" to "失败 log（api.log 尾）",
        "log.empty" to "无 fail 记录",
        "log.note" to "亦喺 logcat: adb logcat -s silverfs",
        "log.close" to "返回 login",
        "permission.title" to "权限",
        "permission.body" to "无法读取 / 写入照片",
        "permission.cta" to "开设置",
        // picker / review / preview
        "picker.title" to "选择照片",
        "review.title" to "类别确认",
        "review.from_server" to "伺服器类别",
        "review.class_pending" to "未拿到类别，队列会再查",
        "preview.title" to "压缩预览",
        "preview.cta" to "加入本机压缩队列",
        "preview.before_after" to "本机压缩预估",
        "review.motion.split" to "Live→本机分开",
        "review.motion.strip" to "Live→剽短",
        "review.override" to "四类覆盖",
        "motion.badge.split" to "Live→本机分开",
        "motion.badge.strip" to "Live→剽短",
        "chip.safe" to "已确认 Server 有原文件",
        "chip.unsafe" to "未在库 / 哈希不符",
        "quality.chip.person" to "person q92",
        "quality.chip.food" to "food q80",
        "quality.chip.docs" to "docs q60",
        "quality.chip.other" to "other q75",
        // queue statuses
        "queue.awaiting_library" to "等待库（未 lookup）",
        "queue.retrying" to "重试中",
        "queue.paused" to "已暂停",
        "queue.bulk.pause" to "暂停",
        "queue.bulk.retry" to "重试",
        "queue.bulk.compress_pending" to "压缩待文件",
        "queue.bulk.clear_done" to "清完成",
        "queue.bulk.clear_bak" to "清备份",
        "bak.sweep" to "清备份中",
        "bak.cleared" to "已清备份",
        "bak.kept" to "备份未核（保留）",
        "queue.motion.sub" to "短片",
        // settings extras
        "settings.connection" to "连接：URL / 账号 / 登出 / deviceId",
        "settings.network" to "网络：Wi‑Fi only（lookup / mark）",
        "settings.local_mode" to "本机模式",
        "settings.auto_scan" to "自动扫描；充电先跑",
        "settings.last_scan" to "上次自动扫描",
        "auto_scan.running" to "自动扫描中",
        "auto_scan.enqueued" to "自动加入队列",
        "auto_scan.replace_hold" to "覆写模式不自动加入队列；请在缩页确认",
        // Phase 2: archive verification
        "main.verify" to "核 Archive",
        "verify.scanning" to "核 Archive 中",
        "verify.ok" to "Archive 核完",
        "verify.missing" to "Archive 缺文件",
        "settings.gps_strip" to "GPS 可剽",
        // pipeline messages
        "pipe.lookup" to "查库",
        "pipe.hash" to "核哈希",
        "pipe.compress" to "本机压缩",
        "pipe.move_video" to "搬影片去 Archive",
        "pipe.move" to "搬去 Archive",
        "pipe.move_kept" to "原保留（删除失败）",
        "status.pending_compress" to "已搬去 Archive，待本机压缩",
        "status.original_deleted" to "原已删除",
        "pipe.skip" to "跳过",
        "pipe.fail" to "失败",
        "video.move.note" to "已备份独立影片：唔压，原样搬",
        "video.move.blocked" to "未 matched：唔搬",
        "space.saved" to "已小",
        "space.will_save" to "将小约",
        "replace.confirm" to "会改本机照片簿文件；Server 原文件唔改",
        "replace.confirm.yes" to "确认覆写",
        "replace.confirm.no" to "返回",
        "already.done" to "已过，跳过",
        // delete-all-copy / recycle bin (web /delete-bin parity)
        "main.recycle" to "在回收 bin",
        "nav.recycle" to "回收 bin",
        "recycle.title" to "回收 bin（已标记删除）",
        "recycle.note" to "库标记该 hash 删除;本机 copy 已移去回收 bin",
        "recycle.empty_state" to "回收 bin 空，无待确认删除",
        "recycle.kept_note" to "永久删除需要用户确认;库原文件唔改",
        "recycle.purge" to "永久删除（已标记）",
        "recycle.empty" to "清空回收",
        "recycle.confirm" to "再次 press 确认永久删除（20 秒）",
        "recycle.purging" to "永久删除中",
        "recycle.purged" to "已永久删除",
        "recycle.purge_failed" to "永久删除失败（未删除本机文件）",
        "recycle.library_safe" to "库原文件唔改",
        "status.recycled" to "已移去回收 bin（等待确认）",
        "pipe.recycle" to "移去回收 bin",
        "pipe.recycle_kept" to "回收 copy 已写入，原删除失败",
        "settings.recycle_root" to "回收 bin 根目录",
        "settings.recycle_pick" to "选择回收文件夹",
        "settings.recycle_default" to "改回 Pictures/SilverFS_Recycle"
    )

    private var strings: Map<String, String> = builtIn

    fun load() {
        val text = readResource("copy.json") ?: return
        val overrides = parseFlatJson(text)
        if (overrides.isNotEmpty()) strings = builtIn + overrides
    }

    fun t(key: String): String = strings[key] ?: key

    private fun readResource(name: String): String? = try {
        val cl = Copy::class.java.getClassLoader()
        if (cl == null) null
        else {
            val stream = cl.getResourceAsStream(name)
            if (stream == null) null
            else {
                val reader = java.io.BufferedReader(java.io.InputStreamReader(stream, "UTF-8"))
                try {
                    reader.readText()
                } finally {
                    reader.close()
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun parseFlatJson(text: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val re = java.util.regex.Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"")
        val mm = re.matcher(text)
        while (mm.find()) {
            val k = mm.group(1)
            if (k != null) out[k] = mm.group(2) ?: ""
        }
        return out
    }
}
