"""Uvicorn --factory 진입점: 토큰이 없으면 서버를 시작하지 않습니다."""
from .api import create_app


def factory():
    return create_app()
