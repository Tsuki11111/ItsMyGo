import { download, get } from './http'
import type { ReportFormat, ReportQuery, ReportView } from './types'

/** 管理端 / 商家端共用的报表 API；scope 决定前缀，商家端后端强制本店 */
export type ReportScope = 'admin' | 'merchant'

function base(scope: ReportScope): string {
  return scope === 'admin' ? '/admin/reports' : '/merchant/reports'
}

export function fetchReport(
  scope: ReportScope,
  type: string,
  query: ReportQuery,
): Promise<ReportView> {
  return get<ReportView>(`${base(scope)}/${type}`, { ...query })
}

/** 导出并触发浏览器下载；文件名与后端一致（ASCII，避免响应头编码问题） */
export function exportReport(
  scope: ReportScope,
  type: string,
  query: ReportQuery,
  format: ReportFormat,
): Promise<void> {
  const filename = `${type}_${query.dateFrom}_${query.dateTo}.${format}`
  return download(`${base(scope)}/${type}/export`, { ...query, format }, filename)
}
