package io.github.rajivk16.pocketwatch.widget

import android.content.Context
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.widget.layout.Word
import io.github.rajivk16.pocketwatch.widget.layout.Words

/** [Words] from the app's string resources (`pw_*`). */
class ResWords(context: Context) : Words {
    private val res = context.applicationContext.resources

    override fun get(word: Word, vararg args: Any): String = if (args.isEmpty()) res.getString(id(word)) else res.getString(id(word), *args)

    private fun id(word: Word): Int = when (word) {
        Word.TITLE_DEFAULT -> R.string.pw_title_default
        Word.LBL_PROCESSOR -> R.string.pw_lbl_processor
        Word.LBL_MEMORY -> R.string.pw_lbl_memory
        Word.LBL_CPU -> R.string.pw_lbl_cpu
        Word.LBL_RAM -> R.string.pw_lbl_ram
        Word.LBL_GPU -> R.string.pw_lbl_gpu
        Word.LBL_BATTERY -> R.string.pw_lbl_battery
        Word.LBL_DISK -> R.string.pw_lbl_disk
        Word.LBL_CLAUDE -> R.string.pw_lbl_claude
        Word.LBL_CLAUDE_SHORT -> R.string.pw_lbl_claude_short
        Word.LBL_SESSIONS -> R.string.pw_lbl_sessions
        Word.LBL_NETWORK -> R.string.pw_lbl_network
        Word.LBL_DOWN -> R.string.pw_lbl_down
        Word.LBL_UP -> R.string.pw_lbl_up
        Word.LBL_POWER -> R.string.pw_lbl_power
        Word.LBL_CORES -> R.string.pw_lbl_cores
        Word.LBL_TOP -> R.string.pw_lbl_top
        Word.ROW_CLOCK -> R.string.pw_row_clock
        Word.ROW_PROCS -> R.string.pw_row_procs
        Word.ROW_TOP -> R.string.pw_row_top
        Word.ROW_USED -> R.string.pw_row_used
        Word.ROW_SWAP -> R.string.pw_row_swap
        Word.ROW_GPU -> R.string.pw_row_gpu
        Word.FOOT_CLAUDE -> R.string.pw_foot_claude
        Word.FOOT_CLAUDE_NONE -> R.string.pw_foot_claude_none
        Word.FOOT_DISK -> R.string.pw_foot_disk
        Word.PULSE_RANGE -> R.string.pw_pulse_range
        Word.FOOT_BATTERY -> R.string.pw_foot_battery
        Word.FOOT_BATTERY_PLUGGED -> R.string.pw_foot_battery_plugged
        Word.FOOT_SESSIONS -> R.string.pw_foot_sessions
        Word.STAMP_LIVE_MS -> R.string.pw_stamp_live_ms
        Word.STAMP_LIVE -> R.string.pw_stamp_live
        Word.STAMP_REMOTE_MS -> R.string.pw_stamp_remote_ms
        Word.STAMP_LIVE_REMOTE -> R.string.pw_stamp_live_remote
        Word.STAMP_ASLEEP_SEEN -> R.string.pw_stamp_asleep_seen
        Word.STAMP_SEEN -> R.string.pw_stamp_seen
        Word.STAMP_ASLEEP -> R.string.pw_stamp_asleep
        Word.STAMP_NO_WIFI_SEEN -> R.string.pw_stamp_no_wifi_seen
        Word.STAMP_NO_WIFI -> R.string.pw_stamp_no_wifi
        Word.STAMP_CONNECTING -> R.string.pw_stamp_connecting
        Word.STAMP_WAIT -> R.string.pw_stamp_wait
        Word.STAMP_PAIR -> R.string.pw_stamp_pair
        Word.STAMP_PAIR_SHORT -> R.string.pw_stamp_pair_short
        Word.STAMP_REPAIR -> R.string.pw_stamp_repair
        Word.STAMP_REPAIR_SHORT -> R.string.pw_stamp_repair_short
        Word.STAMP_LOCKED -> R.string.pw_stamp_locked
        Word.STAMP_CERT -> R.string.pw_stamp_cert
        Word.STAMP_CERT_SHORT -> R.string.pw_stamp_cert_short
        Word.POSTER_PAIR -> R.string.pw_poster_pair
        Word.HINT_PAIR -> R.string.pw_hint_pair
        Word.POSTER_CONNECTING -> R.string.pw_poster_connecting
        Word.HINT_CONNECTING -> R.string.pw_hint_connecting
        Word.POSTER_ASLEEP -> R.string.pw_poster_asleep
        Word.HINT_ASLEEP -> R.string.pw_hint_asleep
        Word.POSTER_NO_WIFI -> R.string.pw_poster_no_wifi
        Word.POSTER_NO_WIFI_SHORT -> R.string.pw_poster_no_wifi_short
        Word.HINT_NO_WIFI -> R.string.pw_hint_no_wifi
        Word.POSTER_REPAIR -> R.string.pw_poster_repair
        Word.HINT_REPAIR -> R.string.pw_hint_repair
        Word.POSTER_LOCKED -> R.string.pw_poster_locked
        Word.HINT_LOCKED -> R.string.pw_hint_locked
        Word.POSTER_CERT -> R.string.pw_poster_cert
        Word.HINT_CERT -> R.string.pw_hint_cert
        Word.CLAUDE_WORKING -> R.string.pw_claude_working
        Word.CLAUDE_IDLE -> R.string.pw_claude_idle
        Word.CLAUDE_NONE -> R.string.pw_claude_none
        Word.CLAUDE_OPEN -> R.string.pw_claude_open
        Word.SESSION_WORKING -> R.string.pw_session_working
        Word.SESSION_IDLE -> R.string.pw_session_idle
        Word.SESSION_MORE -> R.string.pw_session_more
        Word.SESSIONS_NONE -> R.string.pw_sessions_none
        Word.HINT_SESSIONS_NONE -> R.string.pw_hint_sessions_none
        Word.HINT_SESSIONS_OLD_AGENT -> R.string.pw_hint_sessions_old_agent
        Word.NET_LINE -> R.string.pw_net_line
        Word.NET_SCALE -> R.string.pw_net_scale
        Word.POWER_PLUGGED -> R.string.pw_power_plugged
        Word.POWER_UNPLUGGED -> R.string.pw_power_unplugged
        Word.POWER_FULL -> R.string.pw_power_full
        Word.POWER_CHARGING -> R.string.pw_power_charging
        Word.POWER_LEFT -> R.string.pw_power_left
        Word.POWER_ON_BATTERY -> R.string.pw_power_on_battery
        Word.POWER_UPTIME -> R.string.pw_power_uptime
        Word.POWER_NO_BATTERY -> R.string.pw_power_no_battery
        Word.POWER_MAINS -> R.string.pw_power_mains
        Word.SUB_TEMP -> R.string.pw_sub_temp
        Word.SUB_NO_GPU -> R.string.pw_sub_no_gpu
        Word.SUB_DISK_IO -> R.string.pw_sub_disk_io
        Word.LBL_GPU_TEMP -> R.string.pw_lbl_gpu_temp
        Word.LBL_GPU_POWER -> R.string.pw_lbl_gpu_power
        Word.LBL_WIFI -> R.string.pw_lbl_wifi
        Word.LBL_SENSORS -> R.string.pw_lbl_sensors
        Word.ROW_TEMP -> R.string.pw_row_temp
        Word.ROW_WIFI -> R.string.pw_row_wifi
        Word.POWER_HEALTH -> R.string.pw_power_health
        Word.SUB_NO_WIFI -> R.string.pw_sub_no_wifi
        Word.SUB_NO_SENSOR -> R.string.pw_sub_no_sensor
        Word.ACT_READY -> R.string.pw_act_ready
        Word.ACT_READY_SHORT -> R.string.pw_act_ready_short
        Word.ACT_WAITING -> R.string.pw_act_waiting
        Word.ACT_ARMED -> R.string.pw_act_armed
        Word.ACT_RUNNING -> R.string.pw_act_running
        Word.ACT_AGAIN -> R.string.pw_act_again
        Word.ACT_BUSY -> R.string.pw_act_busy
        Word.ACT_NO_AI -> R.string.pw_act_no_ai
        Word.ACT_MODEL_TIME -> R.string.pw_act_model_time
        Word.ACT_EMPTY_TITLE -> R.string.pw_act_empty_title
        Word.HINT_ACTIONS -> R.string.pw_hint_actions
        Word.HEAD_IDLING -> R.string.pw_head_idling
        Word.HEAD_COOL -> R.string.pw_head_cool
        Word.HEAD_WARM -> R.string.pw_head_warm
        Word.HEAD_HARD -> R.string.pw_head_hard
        Word.HEAD_FLAT_OUT -> R.string.pw_head_flat_out
        Word.HEAD_HOT -> R.string.pw_head_hot
        Word.HEAD_HELD_BACK -> R.string.pw_head_held_back
        Word.HEAD_MEMORY -> R.string.pw_head_memory
        Word.HEAD_BATTERY -> R.string.pw_head_battery
        Word.HEAD_QUIET -> R.string.pw_head_quiet
        Word.HEAD_ASLEEP -> R.string.pw_head_asleep
        Word.HEAD_OFF_WIFI -> R.string.pw_head_off_wifi
        Word.HEAD_CONNECTING -> R.string.pw_head_connecting
        Word.HEAD_REPAIR -> R.string.pw_head_repair
        Word.HEAD_LOCKED -> R.string.pw_head_locked
        Word.LEDE_LOAD -> R.string.pw_lede_load
        Word.LEDE_CLAUDE -> R.string.pw_lede_claude
        Word.LBL_UPTIME -> R.string.pw_lbl_uptime
        Word.LBL_CPU_TEMP -> R.string.pw_lbl_cpu_temp
        Word.LBL_FAN -> R.string.pw_lbl_fan
        Word.LBL_FAN_RPM -> R.string.pw_lbl_fan_rpm
        Word.LBL_CPU_POWER -> R.string.pw_lbl_cpu_power
        Word.LBL_UPTIME_SHORT -> R.string.pw_lbl_uptime_short
        Word.LEDE_CLOCK -> R.string.pw_lede_clock
        Word.ACT_SUB_SCRIPT -> R.string.pw_act_sub_script
        Word.CD_VITALS -> R.string.pw_cd_vitals
        Word.CD_PULSE -> R.string.pw_cd_pulse
        Word.CD_PULSE_VALUE -> R.string.pw_cd_pulse_value
        Word.CD_CLAUDE -> R.string.pw_cd_claude
        Word.CD_SESSIONS -> R.string.pw_cd_sessions
        Word.CD_NETWORK -> R.string.pw_cd_network
        Word.CD_POWER -> R.string.pw_cd_power
        Word.CD_ACTIONS -> R.string.pw_cd_actions
        Word.CD_ACTION -> R.string.pw_cd_action
        Word.CD_LIVE -> R.string.pw_cd_live
        Word.CD_SEEN -> R.string.pw_cd_seen
        Word.CD_STALE -> R.string.pw_cd_stale
        Word.CD_UNPAIRED -> R.string.pw_cd_unpaired
        Word.CD_CONNECTING -> R.string.pw_cd_connecting
        Word.CD_ASLEEP -> R.string.pw_cd_asleep
        Word.CD_NO_WIFI -> R.string.pw_cd_no_wifi
        Word.CD_REPAIR -> R.string.pw_cd_repair
        Word.CD_LOCKED -> R.string.pw_cd_locked
        Word.CD_CERT -> R.string.pw_cd_cert
    }
}
