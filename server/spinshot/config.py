"""환경 설정: 운영 비밀값은 이미지/소스에 넣지 않고 .env로 주입합니다."""
from __future__ import annotations
from dataclasses import dataclass
from pathlib import Path
import os


@dataclass(frozen=True)
class Settings:
    data_dir: Path
    api_token: str
    max_photo_bytes: int = 12 * 1024 * 1024
    max_image_pixels: int = 40_000_000
    min_draft_photos: int = 20
    min_final_photos: int = 40
    reconstruct_command: str = ""


def from_env() -> Settings:
    token = os.getenv("SPINSHOT_API_TOKEN", "")
    # 약한/기본 비밀번호로 외부 서비스가 시작되는 것을 차단합니다.
    if (len(token) < 24 or token.lower() in {"change-me", "changeme", "your-token-here"}
            or "CHANGE_TO_A_RANDOM_SECRET" in token):
        raise RuntimeError("SPINSHOT_API_TOKEN에 24자 이상의 임의 비밀값을 설정하세요")
    return Settings(
        data_dir=Path(os.getenv("SPINSHOT_DATA_DIR", "/data")).resolve(),
        api_token=token,
        min_draft_photos=int(os.getenv("SPINSHOT_MIN_DRAFT_PHOTOS", "20")),
        min_final_photos=int(os.getenv("SPINSHOT_MIN_FINAL_PHOTOS", "40")),
        reconstruct_command=os.getenv("SPINSHOT_RECON_COMMAND", "").strip(),
    )
