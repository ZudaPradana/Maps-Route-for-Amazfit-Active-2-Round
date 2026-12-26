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

function formatDistance(meters) {
  if (meters === null || meters === undefined || isNaN(meters) || meters <= 0) return ''
  if (meters >= 1000) {
    return (meters / 1000).toFixed(1) + ' km'
  }
  return Math.round(meters) + ' m'
}

function drawManeuverIcon(canvas, maneuver) {
  if (!canvas) return
  const sz = s(40)
  canvas.clear({ x: 0, y: 0, w: sz, h: sz })

  const GREEN = 0x00ff88
  const YELLOW = 0xffc107
  canvas.setPaint({ color: GREEN, line_width: Math.max(3, s(5)) })

  if (maneuver === 'arrive') {
    canvas.setPaint({ color: YELLOW, line_width: Math.max(3, s(4)) })
    canvas.drawLine({ x1: s(12), y1: s(8), x2: s(12), y2: s(34), color: YELLOW })
    canvas.drawRect({ x1: s(14), y1: s(8), x2: s(32), y2: s(20), color: GREEN })
    return
  }
  if (maneuver === 'turn-left') {
    canvas.drawLine({ x1: s(28), y1: s(33), x2: s(28), y2: s(17), color: GREEN })
    canvas.drawLine({ x1: s(28), y1: s(17), x2: s(8), y2: s(17), color: GREEN })
    canvas.drawLine({ x1: s(8), y1: s(17), x2: s(16), y2: s(9), color: GREEN })
    canvas.drawLine({ x1: s(8), y1: s(17), x2: s(16), y2: s(25), color: GREEN })
    return
  }
  if (maneuver === 'turn-right') {
    canvas.drawLine({ x1: s(12), y1: s(33), x2: s(12), y2: s(17), color: GREEN })
    canvas.drawLine({ x1: s(12), y1: s(17), x2: s(32), y2: s(17), color: GREEN })
    canvas.drawLine({ x1: s(32), y1: s(17), x2: s(24), y2: s(9), color: GREEN })
    canvas.drawLine({ x1: s(32), y1: s(17), x2: s(24), y2: s(25), color: GREEN })
    return
  }
  if (maneuver === 'slight-left') {
    canvas.drawLine({ x1: s(26), y1: s(33), x2: s(26), y2: s(21), color: GREEN })
    canvas.drawLine({ x1: s(26), y1: s(21), x2: s(11), y2: s(8), color: GREEN })
    canvas.drawLine({ x1: s(11), y1: s(8), x2: s(22), y2: s(8), color: GREEN })
    canvas.drawLine({ x1: s(11), y1: s(8), x2: s(11), y2: s(19), color: GREEN })
    return
  }
  if (maneuver === 'slight-right') {
    canvas.drawLine({ x1: s(14), y1: s(33), x2: s(14), y2: s(21), color: GREEN })
    canvas.drawLine({ x1: s(14), y1: s(21), x2: s(29), y2: s(8), color: GREEN })
    canvas.drawLine({ x1: s(29), y1: s(8), x2: s(18), y2: s(8), color: GREEN })
    canvas.drawLine({ x1: s(29), y1: s(8), x2: s(29), y2: s(19), color: GREEN })
    return
  }
  if (maneuver === 'sharp-left') {
    canvas.drawLine({ x1: s(28), y1: s(33), x2: s(28), y2: s(11), color: GREEN })
    canvas.drawLine({ x1: s(28), y1: s(11), x2: s(10), y2: s(28), color: GREEN })
    canvas.drawLine({ x1: s(10), y1: s(28), x2: s(10), y2: s(18), color: GREEN })
    canvas.drawLine({ x1: s(10), y1: s(28), x2: s(20), y2: s(28), color: GREEN })
    return
  }
  if (maneuver === 'sharp-right') {
    canvas.drawLine({ x1: s(12), y1: s(33), x2: s(12), y2: s(11), color: GREEN })
    canvas.drawLine({ x1: s(12), y1: s(11), x2: s(30), y2: s(28), color: GREEN })
    canvas.drawLine({ x1: s(30), y1: s(28), x2: s(30), y2: s(18), color: GREEN })
    canvas.drawLine({ x1: s(30), y1: s(28), x2: s(20), y2: s(28), color: GREEN })
    return
  }
  if (maneuver === 'uturn') {
    canvas.drawLine({ x1: s(29), y1: s(33), x2: s(29), y2: s(11), color: GREEN })
    canvas.drawLine({ x1: s(29), y1: s(11), x2: s(11), y2: s(11), color: GREEN })
    canvas.drawLine({ x1: s(11), y1: s(11), x2: s(11), y2: s(30), color: GREEN })
    canvas.drawLine({ x1: s(11), y1: s(30), x2: s(5), y2: s(23), color: GREEN })
    canvas.drawLine({ x1: s(11), y1: s(30), x2: s(17), y2: s(23), color: GREEN })
    return
  }
  if (maneuver === 'roundabout') {
    canvas.strokeCircle({ center_x: s(20), center_y: s(20), radius: s(9), color: GREEN })
    canvas.drawLine({ x1: s(20), y1: s(29), x2: s(20), y2: s(36), color: GREEN })
    canvas.drawLine({ x1: s(20), y1: s(11), x2: s(20), y2: s(4), color: GREEN })
    return
  }

  // straight
  canvas.drawLine({ x1: s(20), y1: s(34), x2: s(20), y2: s(7), color: GREEN })
  canvas.drawLine({ x1: s(20), y1: s(7), x2: s(9), y2: s(18), color: GREEN })
  canvas.drawLine({ x1: s(20), y1: s(7), x2: s(31), y2: s(18), color: GREEN })
}

Page(
  BasePage({
    state: {
      pollTimer: null,
      sleepTimer: null,
      zoomToastTimer: null,
      keepAwakeTicks: 0,
      alwaysOnDark: false,
      wakeDurationMs: 12000,
      lastWakeKey: '',
      destroyed: false,
      vibrator: null,
      lastManeuver: '',
      pillVisible: false,
      mapSeq: 0,
      zoom: 16,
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

    showZoomToast(text) {
      const toast = this.state.widgets.zoomToast
      if (!toast) return
      toast.setProperty(prop.MORE, {
        text: text,
        visible: true
      })
      if (this.state.zoomToastTimer) {
        clearTimeout(this.state.zoomToastTimer)
      }
      this.state.zoomToastTimer = setTimeout(() => {
        this.state.zoomToastTimer = null
        if (!this.state.destroyed && this.state.widgets.zoomToast) {
          this.state.widgets.zoomToast.setProperty(prop.VISIBLE, false)
        }
      }, 1500)
    },

    setTurnPillVisible(visible) {
      const w = this.state.widgets
      if (this.state.pillVisible === visible) return
      this.state.pillVisible = visible
      try {
        if (w.turnPillBg) w.turnPillBg.setProperty(prop.VISIBLE, visible)
        if (w.arrowCanvas) w.arrowCanvas.setProperty(prop.VISIBLE, visible)
        if (w.distTurn) w.distTurn.setProperty(prop.VISIBLE, visible)
      } catch (e) {}
    },

    changeZoom(delta) {
      const next = Math.max(14, Math.min(18, this.state.zoom + delta))
      this.triggerWake(this.state.wakeDurationMs)
      if (next === this.state.zoom) {
        this.showZoomToast(next + 'x')
        return
      }
      this.state.zoom = next
      this.showZoomToast(next + 'x')
      // Poll immediately so phone renders the new zoom without waiting for timer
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
        color: 0x05090e
      })

      // 2. 100% FULL-SCREEN live OSM map image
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

      // 3. Fallback vector canvas (removed permanently once real OSM map arrives)
      this.state.widgets.canvas = createWidget(widget.CANVAS, {
        x: 0,
        y: 0,
        w: SCREEN_W,
        h: SCREEN_H
      })

      // 4. MINIMAL FLOATING TURN PILL (only shown while navigating — hidden when idle!)
      const pillW = s(196)
      const pillH = s(56)
      const pillX = Math.round((SCREEN_W - pillW) / 2)
      const pillY = s(32)

      this.state.widgets.turnPillBg = createWidget(widget.FILL_RECT, {
        x: pillX,
        y: pillY,
        w: pillW,
        h: pillH,
        radius: Math.round(pillH / 2),
        color: 0x080e16,
        alpha: 225,
        visible: false
      })

      this.state.widgets.arrowCanvas = createWidget(widget.CANVAS, {
        x: pillX + s(18),
        y: pillY + s(8),
        w: s(40),
        h: s(40),
        visible: false
      })

      this.state.widgets.distTurn = createWidget(widget.TEXT, {
        x: pillX + s(66),
        y: pillY,
        w: pillW - s(80),
        h: pillH,
        color: 0xffffff,
        text_size: s(28),
        align_h: align.LEFT,
        align_v: align.CENTER_V,
        text: '',
        visible: false
      })

      // 5. TRANSIENT ZOOM LEVEL TOAST (auto-hides after 1.5s)
      const toastW = s(86)
      const toastH = s(40)
      this.state.widgets.zoomToast = createWidget(widget.TEXT, {
        x: Math.round((SCREEN_W - toastW) / 2),
        y: SCREEN_H - s(76),
        w: toastW,
        h: toastH,
        color: 0x00e5ff,
        text_size: s(24),
        align_h: align.CENTER_H,
        align_v: align.CENTER_V,
        text: '',
        visible: false
      })

      // 6. FLOATING ZOOM + / - BUTTONS (drawn last so always topmost, inset from round bezel)
      const zoomSz = s(60)
      const zoomX = SCREEN_W - s(30) - zoomSz

      createWidget(widget.BUTTON, {
        x: zoomX,
        y: midY - zoomSz - s(10),
        w: zoomSz,
        h: zoomSz,
        radius: Math.round(zoomSz / 2),
        normal_color: 0x0b1420,
        press_color: 0x00e5ff,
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
        normal_color: 0x0b1420,
        press_color: 0x00e5ff,
        color: 0xffffff,
        text_size: s(34),
        text: '-',
        click_func: () => {
          this.changeZoom(-1)
        }
      })

      this.drawMiniMap([])
      this.scheduleNextPoll(250)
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
      if (typeof nav.wakeDurationMs === 'number' && nav.wakeDurationMs >= 5000) {
        this.state.wakeDurationMs = nav.wakeDurationMs
      }
      this.applyDisplayMode(Boolean(nav.alwaysOnDark))

      if (!nav.active) {
        // Pure map when idle — zero status text clutter
        this.setTurnPillVisible(false)
        this.state.lastManeuver = ''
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

      const w = this.state.widgets
      const maneuver = nav.maneuver || 'straight'
      this.setTurnPillVisible(true)

      if (this.state.lastManeuver !== maneuver) {
        this.state.lastManeuver = maneuver
        drawManeuverIcon(w.arrowCanvas, maneuver)
      }

      const distLabel = formatDistance(nav.distanceToTurn)
      w.distTurn.setProperty(prop.TEXT, distLabel || '•')

      if (!this.state.hasRealMap) {
        this.drawMiniMap(nav.routePoints || [])
      }
      this.handleAutoWakeAndVibration(nav)
    },

    drawMiniMap(points) {
      const canvas = this.state.widgets.canvas
      if (!canvas || this.state.hasRealMap) return

      const cx = Math.round(SCREEN_W / 2)
      const cy = Math.round(SCREEN_H * 0.58)
      const scale = (SCREEN_W / 480) * 1.4

      canvas.clear({ x: 0, y: 0, w: SCREEN_W, h: SCREEN_H })

      if (points && points.length >= 2) {
        canvas.setPaint({ color: 0x00e5ff, line_width: Math.max(5, s(8)) })
        for (let i = 0; i < points.length - 1; i++) {
          const p1 = points[i]
          const p2 = points[i + 1]
          if (!p1 || !p2 || p1.length < 2 || p2.length < 2) continue
          canvas.drawLine({
            x1: Math.round(cx + p1[0] * scale),
            y1: Math.round(cy + p1[1] * scale),
            x2: Math.round(cx + p2[0] * scale),
            y2: Math.round(cy + p2[1] * scale),
            color: 0x00e5ff
          })
        }
      }

      canvas.setPaint({ color: 0xffffff, line_width: 2 })
      canvas.drawCircle({
        center_x: cx,
        center_y: cy,
        radius: s(10),
        color: 0x00ff88
      })
      canvas.strokeCircle({
        center_x: cx,
        center_y: cy,
        radius: s(14),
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
      const d = nav.distanceToTurn
      const maneuver = nav.maneuver || 'straight'
      const primaryM = typeof nav.wakePrimaryM === 'number' ? nav.wakePrimaryM : 200
      const finalM = typeof nav.wakeFinalM === 'number' ? nav.wakeFinalM : 50

      let wakeNow = Boolean(nav.wakeNow)
      let wakeKey = nav.wakeKey || ''

      if (!wakeKey) {
        const baseKey = maneuver + '_' + (nav.nextStreet || '')
        if (maneuver === 'arrive' && d <= 35) {
          wakeNow = true
          wakeKey = baseKey + '_arr'
        } else if (d > 0 && d <= finalM) {
          wakeNow = true
          wakeKey = baseKey + '_f'
        } else if (d > finalM && d <= primaryM) {
          wakeNow = true
          wakeKey = baseKey + '_p'
        }
      }

      if (wakeNow && wakeKey && wakeKey !== this.state.lastWakeKey) {
        this.state.lastWakeKey = wakeKey
        if (!this.state.alwaysOnDark) {
          this.triggerWake(this.state.wakeDurationMs)
        }
        this.vibrateForManeuver(maneuver)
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
