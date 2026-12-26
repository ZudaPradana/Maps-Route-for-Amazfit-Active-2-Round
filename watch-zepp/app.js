import { BaseApp } from '@zeppos/zml/base-app'

App(
  BaseApp({
    globalData: {},
    onCreate() {
      console.log('Z-Navigation app created')
    },
    onDestroy() {
      console.log('Z-Navigation app destroyed')
    }
  })
)
