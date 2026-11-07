import { cpSync, createReadStream, readFileSync, statSync } from 'node:fs'
import { extname, join, relative, resolve, sep } from 'node:path'
import { fileURLToPath, URL } from 'node:url'
import { defineConfig, type Plugin } from 'vite'
import vue from '@vitejs/plugin-vue'
import tailwindcss from '@tailwindcss/vite'

const vditorDist = fileURLToPath(new URL('./node_modules/vditor/dist', import.meta.url))
const vditorVersion: string = JSON.parse(
  readFileSync(fileURLToPath(new URL('./node_modules/vditor/package.json', import.meta.url)), 'utf-8'),
).version
// Vditor loads lute, i18n, icons, highlight.js and themes at runtime from
// `${cdn}/dist/...`, defaulting to unpkg. Serving them ourselves keeps the
// editor working offline and behind the GFW; the version in the path makes the
// 30-day static cache safe across upgrades.
const vditorPath = `vendor/vditor-${vditorVersion}`
// Only the lazily fetched runtime is copied; the entry bundles go through Vite.
// MathJax is only used when math.engine is switched from the default KaTeX.
const vditorRuntimeDirs = ['js', 'css', 'images']
const vditorSkipped = join('js', 'mathjax')

// Every published asset URL carries this id on top of the content hash. The
// hash alone keeps a URL stable while its content is unchanged — which is what
// immutable caching wants, until a cache layer stores an error response under
// that URL: browsers and CDN edges then keep serving the failure long after
// the deploy is fixed (this happened with a 403 that survived 20 hours at the
// edge). Bumping the id changes every URL at once, so clients hit fresh cache
// keys instead of waiting for a purge.
const assetBuildId = 'b1'

const contentTypes: Record<string, string> = {
  '.js': 'text/javascript',
  '.css': 'text/css',
  '.json': 'application/json',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.ttf': 'font/ttf',
}

function vditorAssets(): Plugin {
  let outDir = 'dist'
  return {
    name: 'lightbox-vditor-assets',
    configResolved(config) {
      outDir = resolve(config.root, config.build.outDir)
    },
    configureServer(server) {
      const prefix = `${server.config.base}${vditorPath}/dist/`
      server.middlewares.use((req, res, next) => {
        const url = req.url?.split('?')[0]
        if (!url?.startsWith(prefix)) return next()
        const file = resolve(vditorDist, decodeURIComponent(url.slice(prefix.length)))
        if (!file.startsWith(vditorDist + sep) || !statSync(file, { throwIfNoEntry: false })?.isFile()) {
          res.statusCode = 404
          return res.end()
        }
        res.setHeader('Content-Type', contentTypes[extname(file)] ?? 'application/octet-stream')
        createReadStream(file).pipe(res)
      })
    },
    writeBundle() {
      for (const dir of vditorRuntimeDirs) {
        cpSync(join(vditorDist, dir), join(outDir, vditorPath, 'dist', dir), {
          recursive: true,
          filter: (source) => {
            const path = relative(vditorDist, source)
            return path !== vditorSkipped && !path.startsWith(vditorSkipped + sep)
          },
        })
      }
    },
  }
}

export default defineConfig({
  plugins: [tailwindcss(), vue(), vditorAssets()],
  define: {
    __VDITOR_CDN__: JSON.stringify(`/${vditorPath}`),
  },
  build: {
    target: 'es2020',
    cssCodeSplit: true,
    chunkSizeWarningLimit: 800,
    rollupOptions: {
      output: {
        entryFileNames: `assets/[name]-[hash]-${assetBuildId}.js`,
        chunkFileNames: `assets/[name]-[hash]-${assetBuildId}.js`,
        assetFileNames: `assets/[name]-[hash]-${assetBuildId}[extname]`,
        manualChunks(id) {
          if (!id.includes('node_modules')) return undefined
          // The share page only needs the preview renderer, not the editor bundle.
          if (id.includes('vditor/dist/method')) return 'vendor-preview'
          if (id.includes('vditor')) return 'vendor-editor'
          if (id.includes('element-plus') || id.includes('@element-plus')) return 'vendor-element'
          if (id.includes('vue') || id.includes('pinia') || id.includes('vue-router')) return 'vendor-vue'
          if (id.includes('axios')) return 'vendor-http'
          return 'vendor'
        },
      },
    },
  },
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    port: 5173,
  },
})
