import type { Product } from '@/api/types'

/** 商品卡片上的小标签：全部由已有字段推导，不额外存数据 */
export interface ProductTag {
  key: string
  label: string
  /** pink = 平台 / 规格属性；warn = 库存提醒；muted = 服务承诺 */
  tone: 'pink' | 'warn' | 'muted'
}

/** 平台自营店 id（merchants 表 id=1 是平台自营，承接改造前的存量商品） */
const SELF_OPERATED_MERCHANT_ID = 1

/** 低于这个库存就在卡片上提示「仅剩 N 件」 */
const LOW_STOCK_THRESHOLD = 10

/** 一张卡片最多展示两个：三个及以上会在窄卡片上换行，把同排卡片的价格挤得高低不齐 */
const MAX_TAGS = 2

/** 展示顺序（先按信息量挑选，再按这个顺序排） */
const DISPLAY_ORDER = ['self-operated', 'multi-spec', 'low-stock', 'after-sale']

/**
 * 按信息量挑选并排序商品卡片标签。
 * 优先级：仅剩 N 件 > 平台自营 > 多规格 > 支持售后；
 * 「支持售后」是通用承诺，标签放不下时最先被舍弃。
 */
export function productTags(
  product: Pick<Product, 'merchantId' | 'hasSpecs' | 'stock'>,
): ProductTag[] {
  // 按优先级收集候选
  const candidates: ProductTag[] = []
  // 0 件是售罄、10 件以上是正常库存，都只在 1~9 件时提示
  if (product.stock > 0 && product.stock < LOW_STOCK_THRESHOLD) {
    candidates.push({ key: 'low-stock', label: `仅剩 ${product.stock} 件`, tone: 'warn' })
  }
  if (product.merchantId === SELF_OPERATED_MERCHANT_ID) {
    candidates.push({ key: 'self-operated', label: '平台自营', tone: 'pink' })
  }
  if (product.hasSpecs === 1) {
    candidates.push({ key: 'multi-spec', label: '多规格', tone: 'pink' })
  }
  candidates.push({ key: 'after-sale', label: '支持售后', tone: 'muted' })

  // 取前两个，再按固定顺序摆好（避免「仅剩」永远压在第一个的突兀感）
  const picked = candidates.slice(0, MAX_TAGS)
  picked.sort((a, b) => DISPLAY_ORDER.indexOf(a.key) - DISPLAY_ORDER.indexOf(b.key))
  return picked
}
