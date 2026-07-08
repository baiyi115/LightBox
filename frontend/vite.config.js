import { fileURLToPath, URL } from 'node:url';
import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
// https://vite.dev/config/
export default defineConfig({
    plugins: [vue()],
    build: {
        rollupOptions: {
            output: {
                manualChunks: function (id) {
                    if (!id.includes('node_modules'))
                        return undefined;
                    if (id.includes('vditor'))
                        return 'vendor-editor';
                    if (id.includes('element-plus') || id.includes('@element-plus'))
                        return 'vendor-element';
                    if (id.includes('vue') || id.includes('pinia') || id.includes('vue-router'))
                        return 'vendor-vue';
                    if (id.includes('axios'))
                        return 'vendor-http';
                    return 'vendor';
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
});
