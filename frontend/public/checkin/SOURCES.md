# 签到页素材来源

| 文件 | 来源 | 处理 |
|---|---|---|
| `tree.webp` | 用户提供（豆包 AI 生成） | 1932×1932 原图缩放为 1024×1024；按「蓝通道主导」从原图提取 alpha 蒙版抠掉天空与云，保留透明底树体 |

宝箱为内联 SVG（`frontend/src/components/checkin/Chest.vue`），不依赖外部图片。
