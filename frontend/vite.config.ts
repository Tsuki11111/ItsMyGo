import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

// 前后端共用仓库根目录的 .env；Vite 只把 VITE_ 前缀的变量暴露给浏览器。
const envDir = fileURLToPath(new URL('..', import.meta.url))

export default defineConfig(({ mode }) => {
  // 第三个参数传 '' 表示不限前缀，这样 SERVER_PORT / API_TARGET 这类
  // 只给开发服务器自己用的配置也能从项目根 .env 读到（不会下发到浏览器）。
  const env = loadEnv(mode, envDir, '')
  // 代理目标优先级：进程环境变量 API_TARGET（临时验证用）→ .env 的 API_TARGET
  // → 后端端口（.env 的 SERVER_PORT，缺省 8080）。本机 8080 被 Tomcat 占着时，
  // 在 .env 里写 SERVER_PORT，前后端端口就一起跟着走，不依赖某台机器的环境变量。
  const apiTarget = process.env.API_TARGET || env.API_TARGET || `http://localhost:${env.SERVER_PORT || 8080}`

  return {
    envDir,
    envPrefix: 'VITE_',
    plugins: [vue()],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url)),
      },
    },
    server: {
      // PORT 优先 —— 让预览 / 测试工具能挑空闲端口，避免和已在跑的 dev server 撞车。
      // 平时 `npm run dev` 没设 PORT，仍然是 5173。
      port: Number(process.env.PORT) || 5173,
      // 开发时把 /api 代理到后端 —— 这样浏览器看到的是同源请求，
      // 后端一行 CORS 配置都不用加。生产环境用 Nginx 做同样的事。
      proxy: {
        '/api': {
          target: apiTarget,
          changeOrigin: true,
        },
        // 图片和 Nginx 生产环境一样走同源路径，开发时由 Vite 反代到 MinIO
        '/its-my-go-product-images': {
          target: process.env.MINIO_TARGET || 'http://localhost:9000',
          changeOrigin: true,
        },
        // 客服召回图片：RAG 的 MinIO（rag_helper 当前映射 9000）
        '/rag-images': {
          target: process.env.RAG_MINIO_TARGET || 'http://localhost:9000',
          changeOrigin: true,
          rewrite: (path) => path.replace(/^\/rag-images/, ''),
        },
      },
    },
  }
})
