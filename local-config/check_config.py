#!/usr/bin/env python3
"""检查 DeepSeek + OpenAI 配置完整性；不会连接模型、Nacos 或任何外部服务。"""

from __future__ import annotations

import argparse
import os
import re
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parent
NACOS = ROOT / "nacos"
PROMPTS = NACOS / "prompts"

EXPECTED_PROMPTS = [
    "system-chat-message.txt",
    "route-agent-system-message.txt",
    "recommend-agent-system-message.txt",
    "buy-agent-system-message.txt",
    "consult-agent-system-message.txt",
    "knowledge-agent-system-message.txt",
    "text-system-chat-message.txt",
]

REQUIRED_ENV = [
    "TJ_DEEPSEEK_API_KEY",
    "TJ_OPENAI_API_KEY",
    "SPRING_CLOUD_NACOS_PASSWORD",
    "TJ_MYSQL_USERNAME",
    "TJ_MYSQL_PASSWORD",
]

REQUIRED_CONFIG_LINES = [
    "base-url: ${TJ_OPENAI_BASE_URL:https://api.openai.com}",
    "api-key: ${TJ_OPENAI_API_KEY}",
    "model: ${TJ_OPENAI_EMBEDDING_MODEL:text-embedding-3-small}",
    "model: ${TJ_OPENAI_TTS_MODEL:gpt-4o-mini-tts}",
    "model: ${TJ_OPENAI_STT_MODEL:whisper-1}",
    "index-name: ${TJ_ES_VECTOR_INDEX:spring-ai-document-index}",
    "base-url: ${TJ_DEEPSEEK_BASE_URL:https://api.deepseek.com}",
    "api-key: ${TJ_DEEPSEEK_API_KEY}",
    "model: ${TJ_DEEPSEEK_CHAT_MODEL:deepseek-flash}",
    "enabled: ${TJ_AI_AUDIO_ENABLED:true}",
]


def read_env_file(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.exists():
        return values
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        if line.startswith("export "):
            line = line[7:].lstrip()
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--allow-missing-secrets", action="store_true", help="只检查文件与占位符，不要求真实 Key 已填写")
    args = parser.parse_args()
    errors: list[str] = []
    notes: list[str] = []

    expected_yaml = ["aigc-service.yaml", "shared-spring.yaml", "shared-redis.yaml", "shared-logs.yaml", "shared-feign.yaml", "shared-mybatis.yaml"]
    for name in expected_yaml:
        if not (NACOS / name).is_file():
            errors.append(f"缺少 Nacos 模板: nacos/{name}")

    for name in EXPECTED_PROMPTS:
        path = PROMPTS / name
        if not path.is_file() or not path.read_text(encoding="utf-8").strip():
            errors.append(f"缺少或为空的提示词: prompts/{name}")

    aigc_text = (NACOS / "aigc-service.yaml").read_text(encoding="utf-8")
    secret_like = re.compile(r"sk-[A-Za-z0-9_-]{16,}|eyJ[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{10,}")
    for path in [*NACOS.glob("*.yaml"), *PROMPTS.glob("*.txt")]:
        if secret_like.search(path.read_text(encoding="utf-8")):
            errors.append(f"疑似含明文密钥或令牌: {path.relative_to(ROOT)}")

    env_example = read_env_file(ROOT / "env.example")
    local_env = read_env_file(ROOT / ".env.local")
    effective_env = {**env_example, **{k: v for k, v in local_env.items() if v}, **os.environ}

    for line in REQUIRED_CONFIG_LINES:
        if line not in aigc_text:
            errors.append(f"aigc-service.yaml 缺少配置: {line}")

    # DeepSeek 独立负责 Chat，OpenAI 负责 Embedding/Audio，默认不启用 Ollama 或百炼。
    if not re.search(r"dashscope:\s*\n\s+chat:\s*\n\s+enabled: false\s*\n\s+embedding:\s*\n\s+enabled: false", aigc_text):
        errors.append("spring.ai.dashscope 下 chat 与 embedding 均必须关闭")
    if not re.search(r"openai:\s*\n\s+base-url:.*\n\s+api-key:.*\n\s+chat:\s*\n\s+enabled: false\s*\n\s+embedding:\s*\n\s+enabled: true", aigc_text, re.S):
        errors.append("标准 OpenAI 必须关闭 chat 并启用 embedding")
    if not re.search(r"ollama:\s*\n\s+base-url:.*\n\s+chat:\s*\n\s+enabled: false\s*\n\s+embedding:\s*\n\s+enabled: false", aigc_text, re.S):
        errors.append("默认应关闭 Ollama，避免出现多个 EmbeddingModel；仅在 OpenAI 无 Embedding 时手动切换")
    if not re.search(r"deepseek:\s*\n\s+base-url:.*\n\s+api-key:.*", aigc_text, re.S):
        errors.append("缺少 tj.ai.deepseek 独立连接配置")

    active_yaml = "\n".join(
        raw
        for raw in (
            aigc_text
            + "\n"
            + (NACOS / "shared-redis.yaml").read_text(encoding="utf-8")
            + "\n"
            + (NACOS / "shared-mybatis.yaml").read_text(encoding="utf-8")
        ).splitlines()
        if not raw.lstrip().startswith("#")
    )
    placeholders = set(re.findall(r"\$\{(TJ_[A-Z0-9_]+)(?::[^}]*)?\}", active_yaml))
    for name in sorted(placeholders):
        if name not in env_example:
            errors.append(f"env.example 未声明占位符: {name}")

    if not (ROOT / ".env.local").exists():
        notes.append("尚未创建 local-config/.env.local；真实值应只写入该文件或进程环境变量。")

    missing = [name for name in REQUIRED_ENV if not effective_env.get(name)]
    if missing:
        message = "缺少必填环境变量: " + ", ".join(missing)
        if args.allow_missing_secrets:
            notes.append(message + "（静态检查模式忽略）")
        else:
            errors.append(message)

    if not effective_env.get("TJ_REDIS_PASSWORD"):
        notes.append("TJ_REDIS_PASSWORD 为空；仅当 Redis 未启用认证时可以留空。")

    for note in notes:
        print(f"[INFO] {note}")
    for error in errors:
        print(f"[ERROR] {error}", file=sys.stderr)
    if errors:
        return 1
    print(f"[OK] {len(expected_yaml)} 份 YAML 模板、{len(EXPECTED_PROMPTS)} 份提示词及 {len(placeholders)} 个配置占位符检查通过。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
