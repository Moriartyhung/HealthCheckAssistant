// V2 Demo 開關：只有「Vite 開發模式 + MSW 模擬模式 + 明確設定 VITE_V2_DEMO=true」三者同時成立才啟用。
// 正式建置（production）時 import.meta.env.DEV 為 false，永遠不啟用。
export function v2DemoEnabled(): boolean {
  return import.meta.env.DEV === true
    && import.meta.env.VITE_USE_MSW === 'true'
    && import.meta.env.VITE_V2_DEMO === 'true'
}
