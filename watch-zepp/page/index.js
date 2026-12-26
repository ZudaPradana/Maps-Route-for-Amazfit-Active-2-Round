import { BasePage } from '@zeppos/zml/base-page'
import { createWidget, deleteWidget, widget, align, prop, event } from '@zos/ui'
import { rmSync } from '@zos/fs'
import { getDeviceInfo } from '@zos/device'
import {
  setPageBrightTime,
  resetPageBrightTime,
  pauseDropWristScreenOff,
  resetDropWristScreenOff
} from '@zos/display'
import { Vibrator } from '@zos/sensor'

let SCREEN_W = 466
let SCREEN_H = 466
try {
  const info = getDeviceInfo()
  if (info && info.width > 0) SCREEN_W = info.width
  if (info && info.height > 0) SCREEN_H = info.height
} catch (e) {}

function s(v) {
  return Math.round((v * SCREEN_W) / 480)
}

function getClockText() {
  try {
    const d = new Date()
    const hh = String(d.getHours()).padStart(2, '0')
    const mm = String(d.getMinutes()).padStart(2, '0')
    return hh + ':' + mm
  } catch (e) {
    return ''
  }
}

Page(
  BasePage({
    state: {
      pollTimer: null,
      sleepTimer: null,
      clockTimer: null,
      zoomToastTimer: null,
      keepAwakeTicks: 0,
      alwaysOnDark: false,
      wakeDurationMs: 12000,
      lastWakeKey: '',
      lastRerouteSeq: -1,
      lastClockText: '',
      destroyed: false,
      vibrator: null,
      mapSeq: 0,
      zoom: 18,
      hasRealMap: false,
      mapImgPath: '',
      widgets: {}
    },

    onInit() {
      this.state.destroyed = false
      this.triggerWake(10000)
      try {
        this.state.vibrator = new Vibrator()
      } catch (e) {}
    },

    triggerWake(durationMs) {
      const ms = Math.max(5000, Math.min(60000, durationMs || this.state.wakeDurationMs || 12000))
      if (this.state.sleepTimer) {
        clearTimeout(this.state.sleepTimer)
        this.state.sleepTimer = null
      }
      this.updateClock()
      try {
        setPageBrightTime({ brightTime: ms })
        pauseDropWristScreenOff({ duration: ms })
      } catch (e) {}

      if (!this.state.alwaysOnDark) {
        this.state.sleepTimer = setTimeout(() => {
          this.state.sleepTimer = null
          if (!this.state.destroyed && !this.state.alwaysOnDark) {
            this.sleepScreen()
          }
        }, ms)
      }
    },

    keepAlwaysOnAwake() {
      try {
        setPageBrightTime({ brightTime: 60000 })
        pauseDropWristScreenOff({ duration: 60000 })
      } catch (e) {}
    },

    sleepScreen() {
      if (this.state.sleepTimer) {
        clearTimeout(this.state.sleepTimer)
        this.state.sleepTimer = null
      }
      try {
        resetPageBrightTime()
        resetDropWristScreenOff()
      } catch (e) {}
    },

    applyDisplayMode(alwaysOnDark) {
      const next = Boolean(alwaysOnDark)
      if (next === this.state.alwaysOnDark) return
      this.state.alwaysOnDark = next
      this.state.keepAwakeTicks = 0
      if (next) {
        if (this.state.sleepTimer) {
          clearTimeout(this.state.sleepTimer)
          this.state.sleepTimer = null
        }
        this.keepAlwaysOnAwake()
      } else {
        this.sleepScreen()
      }
    },

    updateClock() {
      const txt = getClockText()
      if (!txt || txt === this.state.lastClockText) return
      this.state.lastClockText = txt
      if (this.state.widgets.clockText) {
        try {
          this.state.widgets.clockText.setProperty(prop.TEXT, txt)
        } catch (e) {}
      }
    },

    showZoomToast(text) {
      const bg = this.state.widgets.zoomToastBg
      const toast = this.state.widgets.zoomToast
      if (!toast) return
      try {
        if (bg) bg.setProperty(prop.VISIBLE, true)
        toast.setProperty(prop.TEXT, text)
        toast.setProperty(prop.VISIBLE, true)
      } catch (e) {}
      if (this.state.zoomToastTimer) {
        clearTimeout(this.state.zoomToastTimer)
      }
      this.state.zoomToastTimer = setTimeout(() => {
        this.state.zoomToastTimer = null
        if (!this.state.destroyed) {
          try {
            if (this.state.widgets.zoomToastBg) {
              this.state.widgets.zoomToastBg.setProperty(prop.VISIBLE, false)
            }
            if (this.state.widgets.zoomToast) {
              this.state.widgets.zoomToast.setProperty(prop.VISIBLE, false)
            }
          } catch (e) {}
        }
      }, 1500)
    },

    changeZoom(delta) {
      const next = Math.max(16, Math.min(20, this.state.zoom + delta))
      this.triggerWake(this.state.wakeDurationMs)
      this.vibrateShort()
      if (next === this.state.zoom) {
        this.showZoomToast(next + 'x')
        return
      }
      this.state.zoom = next
      this.showZoomToast(next + 'x')
      this.fetchNav()
    },

    build() {
      const midY = Math.round(SCREEN_H / 2)

      // 1. AMOLED base background
      createWidget(widget.FILL_RECT, {
        x: 0,
        y: 0,
        w: SCREEN_W,
        h: SCREEN_H,
        color: 0x0a0f18
      })

      // 2. 100% FULL-SCREEN pure map image (Android Auto dark palette + blue route + puck)
      this.state.widgets.mapImg = createWidget(widget.IMG, {
        x: 0,
        y: 0,
        w: SCREEN_W,
        h: SCREEN_H,
        auto_scale: true,
        src: 'map_bg.png'
      })

      // Tap anywhere on the map to wake screen & refresh immediately
      if (this.state.widgets.mapImg && typeof this.state.widgets.mapImg.addEventListener === 'function') {
        try {
          this.state.widgets.mapImg.addEventListener(event.CLICK_UP, () => {
            this.triggerWake(this.state.wakeDurationMs)
            this.fetchNav()
          })
        } catch (e) {}
      }

      // 3. Fallback vector canvas (removed permanently once real OSM map loads)
      this.state.widgets.canvas = createWidget(widget.CANVAS, {
        x: 0,
        y: 0,
        w: SCREEN_W,
        h: SCREEN_H
      })

      // 4. SMALL CURRENT TIME CLOCK (centered symmetrically at bottom curve)
      const clockW = s(106)
      const clockH = s(36)
      const clockX = Math.round((SCREEN_W - clockW) / 2)
      const clockY = SCREEN_H - s(54)

      createWidget(widget.FILL_RECT, {
        x: clockX,
        y: clockY,
        w: clockW,
        h: clockH,
        radius: Math.round(clockH / 2),
        color: 0x080d14,
        alpha: 205
      })

      this.state.lastClockText = getClockText()
      this.state.widgets.clockText = createWidget(widget.TEXT, {
        x: clockX,
        y: clockY,
        w: clockW,
        h: clockH,
        color: 0xe6edf5,
        text_size: s(22),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text: this.state.lastClockText
      })

      // 5. TRANSIENT ZOOM LEVEL TOAST (pill above clock, auto-hides after 1.5s)
      const toastW = s(88)
      const toastH = s(36)
      const toastX = Math.round((SCREEN_W - toastW) / 2)
      const toastY = clockY - s(44)
      this.state.widgets.zoomToastBg = createWidget(widget.FILL_RECT, {
        x: toastX,
        y: toastY,
        w: toastW,
        h: toastH,
        radius: Math.round(toastH / 2),
        color: 0x0d1a2c,
        alpha: 230,
        visible: false
      })
      this.state.widgets.zoomToast = createWidget(widget.TEXT, {
        x: toastX,
        y: toastY,
        w: toastW,
        h: toastH,
        color: 0x33b5ff,
        text_size: s(22),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text: '',
        visible: false
      })

      // 6. FLOATING ZOOM + / - BUTTONS (right edge, larger touch target, always topmost)
      const zoomSz = s(64)
      const zoomX = SCREEN_W - s(26) - zoomSz

      createWidget(widget.BUTTON, {
        x: zoomX,
        y: midY - zoomSz - s(10),
        w: zoomSz,
        h: zoomSz,
        radius: Math.round(zoomSz / 2),
        normal_color: 0x0d1522,
        press_color: 0x0088ff,
        color: 0xffffff,
        text_size: s(34),
        text: '+',
        click_func: () => {
          this.changeZoom(1)
        }
      })

      createWidget(widget.BUTTON, {
        x: zoomX,
        y: midY + s(10),
        w: zoomSz,
        h: zoomSz,
        radius: Math.round(zoomSz / 2),
        normal_color: 0x0d1522,
        press_color: 0x0088ff,
        color: 0xffffff,
        text_size: s(34),
        text: '-',
        click_func: () => {
          this.changeZoom(-1)
        }
      })

      this.drawMiniMap([])
      this.scheduleNextPoll(250)
      this.state.clockTimer = setInterval(() => {
        if (!this.state.destroyed) this.updateClock()
      }, 15000)
    },

    onReceivedFile(file) {
      if (!file) return
      file.on('change', (eventData) => {
        if (this.state.destroyed) return
        const readyState = eventData && eventData.data ? eventData.data.readyState : ''
        if (readyState === 'transferred' && file.filePath) {
          const params = file.params || {}
          if (params.type === 'map') {
            const newSeq = parseInt(params.seq || '0', 10) || this.state.mapSeq + 1
            this.state.mapSeq = newSeq
            this.showMapImage(file.filePath)
          }
        }
      })
    },

    showMapImage(filePath) {
      const prevPath = this.state.mapImgPath
      this.state.mapImgPath = filePath
      this.state.hasRealMap = true

      if (this.state.widgets.canvas) {
        try {
          this.state.widgets.canvas.clear({ x: 0, y: 0, w: SCREEN_W, h: SCREEN_H })
          deleteWidget(this.state.widgets.canvas)
        } catch (e) {}
        this.state.widgets.canvas = null
      }

      if (this.state.widgets.mapImg) {
        this.state.widgets.mapImg.setProperty(prop.MORE, {
          x: 0,
          y: 0,
          w: SCREEN_W,
          h: SCREEN_H,
          auto_scale: true,
          src: filePath
        })
      }

      if (prevPath && prevPath !== filePath) {
        try {
          rmSync({ path: prevPath })
        } catch (e) {}
      }
    },

    scheduleNextPoll(delayMs) {
      if (this.state.destroyed) return
      if (this.state.pollTimer) {
        clearTimeout(this.state.pollTimer)
      }
      this.state.pollTimer = setTimeout(() => {
        this.fetchNav()
      }, delayMs)
    },

    fetchNav() {
      if (this.state.destroyed) return
      this.request(
        { method: 'GET_NAV', mapSeq: this.state.mapSeq, zoom: this.state.zoom },
        { timeout: 5000 }
      )
        .then((res) => {
          if (this.state.destroyed) return
          if (res && res.ok && res.data) {
            this.updateUI(res.data)
          }
          this.scheduleNextPoll(1000)
        })
        .catch(() => {
          if (this.state.destroyed) return
          this.scheduleNextPoll(1500)
        })
    },

    updateUI(nav) {
      this.updateClock()
      if (typeof nav.wakeDurationMs === 'number' && nav.wakeDurationMs >= 5000) {
        this.state.wakeDurationMs = nav.wakeDurationMs
      }
      this.applyDisplayMode(Boolean(nav.alwaysOnDark))

      if (!nav.active) {
        if (!this.state.hasRealMap) {
          this.drawMiniMap([])
        }
        return
      }

      if (this.state.alwaysOnDark) {
        this.state.keepAwakeTicks++
        if (this.state.keepAwakeTicks >= 40) {
          this.state.keepAwakeTicks = 0
          this.keepAlwaysOnAwake()
        }
      }

      if (!this.state.hasRealMap) {
        this.drawMiniMap(nav.routePoints || [])
      }
      this.handleAutoWakeAndVibration(nav)
    },

    drawMiniMap(points) {
      const canvas = this.state.widgets.canvas
      if (!canvas || this.state.hasRealMap) return

      const cx = Math.round(SCREEN_W / 2)
      const cy = Math.round(SCREEN_H * 0.67)
      const scale = (SCREEN_W / 480) * 1.4

      canvas.clear({ x: 0, y: 0, w: SCREEN_W, h: SCREEN_H })

      if (points && points.length >= 2) {
        canvas.setPaint({ color: 0x0088ff, line_width: Math.max(6, s(10)) })
        for (let i = 0; i < points.length - 1; i++) {
          const p1 = points[i]
          const p2 = points[i + 1]
          if (!p1 || !p2 || p1.length < 2 || p2.length < 2) continue
          canvas.drawLine({
            x1: Math.round(cx + p1[0] * scale),
            y1: Math.round(cy + p1[1] * scale),
            x2: Math.round(cx + p2[0] * scale),
            y2: Math.round(cy + p2[1] * scale),
            color: 0x0088ff
          })
        }
      }

      canvas.drawCircle({
        center_x: cx,
        center_y: cy,
        radius: s(14),
        color: 0x1a73e8
      })
      canvas.drawCircle({
        center_x: cx,
        center_y: cy,
        radius: s(6),
        color: 0xffffff
      })
    },

    vibrateShort() {
      if (!this.state.vibrator) return
      try {
        this.state.vibrator.stop()
        this.state.vibrator.setMode(27)
        this.state.vibrator.start()
      } catch (e) {}
    },

    vibratePattern(count, gapMs) {
      const gap = gapMs || 280
      for (let i = 0; i < count; i++) {
        setTimeout(() => {
          if (!this.state.destroyed) {
            this.vibrateShort()
          }
        }, i * gap)
      }
    },

    vibrateForManeuver(maneuver) {
      if (maneuver === 'turn-left' || maneuver === 'slight-left' || maneuver === 'sharp-left') {
        this.vibratePattern(2, 260)
      } else if (maneuver === 'turn-right' || maneuver === 'slight-right' || maneuver === 'sharp-right') {
        this.vibratePattern(3, 240)
      } else if (maneuver === 'uturn' || maneuver === 'arrive') {
        this.vibratePattern(4, 220)
      } else {
        this.vibrateShort()
      }
    },

    handleAutoWakeAndVibration(nav) {
      // Reroute alert: gentle vibrate only (no screen wake to save AMOLED battery)
      if (typeof nav.rerouteSeq === 'number') {
        if (this.state.lastRerouteSeq === -1) {
          this.state.lastRerouteSeq = nav.rerouteSeq
        } else if (nav.rerouteSeq !== this.state.lastRerouteSeq) {
          this.state.lastRerouteSeq = nav.rerouteSeq
          this.vibratePattern(3, 180)
        }
      }

      const d = nav.distanceToTurn
      const maneuver = nav.maneuver || 'straight'
      const wakeScreen = Boolean(nav.wakeNow)
      const hasVibrateFlag = typeof nav.vibrateNow === 'boolean'
      const vibrateNow = hasVibrateFlag ? nav.vibrateNow : wakeScreen
      const wakeKey = nav.wakeKey || ''

      if ((wakeScreen || vibrateNow) && wakeKey && wakeKey !== this.state.lastWakeKey) {
        this.state.lastWakeKey = wakeKey
        if (wakeScreen && !this.state.alwaysOnDark) {
          this.triggerWake(this.state.wakeDurationMs)
        }
        if (vibrateNow) {
          this.vibrateForManeuver(maneuver)
        }
      } else if (!hasVibrateFlag && d > 0 && d <= 200) {
        // Fallback only for legacy payloads without vibrateNow/wakeKey
        const baseKey = maneuver + '_' + (nav.nextStreet || '')
        const bucket = d <= 50 ? '_50' : d <= 100 ? '_100' : '_200'
        const fallbackKey = baseKey + bucket
        if (fallbackKey !== this.state.lastWakeKey && maneuver !== 'straight') {
          this.state.lastWakeKey = fallbackKey
          this.vibrateForManeuver(maneuver)
        }
      }
    },

    onDestroy() {
      this.state.destroyed = true
      if (this.state.pollTimer) {
        clearTimeout(this.state.pollTimer)
        this.state.pollTimer = null
      }
      if (this.state.sleepTimer) {
        clearTimeout(this.state.sleepTimer)
        this.state.sleepTimer = null
      }
      if (this.state.clockTimer) {
        clearInterval(this.state.clockTimer)
        this.state.clockTimer = null
      }
      if (this.state.zoomToastTimer) {
        clearTimeout(this.state.zoomToastTimer)
        this.state.zoomToastTimer = null
      }
      if (this.state.mapImgPath) {
        try {
          rmSync({ path: this.state.mapImgPath })
        } catch (e) {}
        this.state.mapImgPath = ''
      }
      if (this.state.vibrator) {
        try {
          this.state.vibrator.stop()
        } catch (e) {}
      }
      try {
        resetPageBrightTime()
        resetDropWristScreenOff()
      } catch (e) {}
    }
  })
)
