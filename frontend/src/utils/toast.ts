/**
 * Single entry point for transient messages. Callers depend on this module, not
 * on Element Plus, so the toast implementation can be swapped in one place.
 */
export { ElMessage as toast } from 'element-plus/es/components/message/index'
