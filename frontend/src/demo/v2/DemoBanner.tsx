/** 每個 V2 Demo 頁面頂端的固定標示，不可關閉。 */
export function DemoBanner() {
  return <div className="v2-demo-banner" role="note" aria-label="Demo 模擬資料標示">
    <strong>Demo／模擬資料</strong>
    <span>非 Oracle 真實資料，也不會呼叫正式 V2 API；資料只存在本頁記憶體，重新整理即重設。</span>
    <span>流程中標示「暫定」的規則尚未獲後端核定，Visit／Task／Execution 欄位也不是最終 API 契約。</span>
  </div>
}
