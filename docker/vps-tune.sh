#!/usr/bin/env bash
# ==============================================================================
# LightBox 低配 VPS 一键优化与环境准备脚本 (适用于 1C1G / 1C2G / 2C2G 服务器)
# 作用:
# 1. 自动检查并创建 2GB Swap 虚拟内存交换区（彻底解决小内存 VPS 容器构建/启动 OOM 崩溃）
# 2. 调优 Linux 内核虚拟内存参数 (vm.swappiness=10, vm.vfs_cache_pressure=50)
# 3. 调大系统文件句柄数限制 (nofile 65535)
# 4. 优化 Docker 容器日志大小限制，防止磁盘日志撑爆
# ==============================================================================

set -euo pipefail

echo "========================================================"
echo "    LightBox 低配 VPS 资源与性能一键优化脚本"
echo "========================================================"

if [[ $EUID -ne 0 ]]; then
   echo "[ERROR] 请使用 root 权限运行此脚本: sudo bash $0" 
   exit 1
fi

TOTAL_MEM_KB=$(grep MemTotal /proc/meminfo | awk '{print $2}')
TOTAL_MEM_MB=$((TOTAL_MEM_KB / 1024))
echo "[INFO] 当前主机物理内存: ${TOTAL_MEM_MB} MB"

# 1. 检查并创建 Swap 交换分区 (如果总 Swap 小于 1GB)
SWAP_TOTAL_KB=$(grep SwapTotal /proc/meminfo | awk '{print $2}')
SWAP_TOTAL_MB=$((SWAP_TOTAL_KB / 1024))

if [[ $SWAP_TOTAL_MB -lt 1024 ]]; then
    echo "[INFO] 当前 Swap 仅 ${SWAP_TOTAL_MB} MB，正在为低配 VPS 创建 2048MB Swap 交换文件..."
    SWAP_FILE="/swapfile_lightbox"
    if [[ ! -f "$SWAP_FILE" ]]; then
        fallocate -l 2G "$SWAP_FILE" || dd if=/dev/zero of="$SWAP_FILE" bs=1M count=2048
        chmod 600 "$SWAP_FILE"
        mkswap "$SWAP_FILE"
        swapon "$SWAP_FILE"
        if ! grep -q "$SWAP_FILE" /etc/fstab; then
            echo "$SWAP_FILE none swap sw 0 0" >> /etc/fstab
        fi
        echo "[SUCCESS] 2GB Swap 创建并挂载成功！"
    fi
else
    echo "[INFO] 当前已有 Swap 交换分区 (${SWAP_TOTAL_MB} MB)，跳过新建。"
fi

# 2. 优化 Linux 内核虚拟内存参数
echo "[INFO] 配置内核参数以优化小内存下的磁盘与内存换入换出..."
cat << 'EOF' > /etc/sysctl.d/99-lightbox-vps.conf
# 减少积极换出物理内存，仅在内存紧张时使用 swap，保护应用低延迟
vm.swappiness = 10
# 倾向于保留文件系统缓存，加快常用读操作
vm.vfs_cache_pressure = 50
# 允许内存过度提交 (Overcommit)，避免 Redis BGSAVE 时因虚拟地址空间分配拒绝 Fork
vm.overcommit_memory = 1
# 增加 TCP 监听连接积压队列
net.core.somaxconn = 1024
EOF

sysctl --system >/dev/null 2>&1 || true
echo "[SUCCESS] 内核虚拟内存参数已生效！"

# 3. 优化系统文件句柄
echo "[INFO] 调优系统最大文件描述符 limits..."
cat << 'EOF' > /etc/security/limits.d/99-lightbox.conf
* soft nofile 65535
* hard nofile 65535
* soft nproc 65535
* hard nproc 65535
EOF

# 4. 优化 Docker 守护进程日志限制 (防止小硬盘 20G/30G 被容器日志撑爆)
DOCKER_DAEMON_CONF="/etc/docker/daemon.json"
if [[ -d "/etc/docker" ]]; then
    if [[ ! -f "$DOCKER_DAEMON_CONF" ]]; then
        cat << 'EOF' > "$DOCKER_DAEMON_CONF"
{
  "log-driver": "json-file",
  "log-opts": {
    "max-size": "20m",
    "max-file": "3"
  }
}
EOF
        echo "[SUCCESS] 已配置 Docker 日志轮转上限 (单容器最多 20MB x 3)。"
        systemctl reload docker >/dev/null 2>&1 || true
    fi
fi

echo "========================================================"
echo " [SUCCESS] 低配 VPS 优化完成！"
echo " 推荐启动方式:"
echo "   1. 基础轻量模式 (仅 MySQL + Redis + MinIO + LightBox，约 450MB 活跃内存):"
echo "      docker compose up -d"
echo ""
echo "   2. 完整模式 (带 RocketMQ 异步通知桥接，需 2GB+ 内存):"
echo "      docker compose --profile mq up -d"
echo "========================================================"
