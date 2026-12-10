package kr.lastore.spinshot

/** Android와 무관한 순수 비즈니스 규칙. 로컬 kotlinc에서도 검사할 수 있습니다. */
object Rules {
    const val DRAFT_SUGGESTION = 20
    const val FINAL_SUGGESTION = 40
    val photoKinds = setOf("base", "upper", "main", "front", "left", "right", "back", "top", "damage", "parts")

    /** 서버 파일 경로에 실물 ID를 사용하므로 슬래시·공백·경로 이동 문자열을 차단. */
    fun validObjectId(value: String) = value.matches(Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,89}$"))
    fun taskError(name: String, objectId: String): String? = when {
        name.isBlank() -> "상품명을 입력해 주세요"
        name.length > 180 -> "상품명은 180자 이내로 입력해 주세요"
        !validObjectId(objectId) -> "실물 ID는 영문/숫자로 시작하고 영문·숫자·-·_만 사용할 수 있습니다"
        else -> null
    }
    fun canDraft(shots: Int) = shots >= DRAFT_SUGGESTION
    fun canFinal(shots: Int) = shots >= FINAL_SUGGESTION
    fun isGenerating(status: String) = status == "queued" || status == "processing"
    fun generationNotice(status: String?, sending: Boolean): String? = when {
        status == "processing" -> "3D 이미지 생성 중이니 기다려 주세요."
        status == "queued" -> "3D 생성 대기 중입니다. 잠시 기다려 주세요."
        sending -> "사진을 전송하고 3D 생성 요청을 보내는 중입니다."
        else -> null
    }
    fun displayStatus(code: String) = when (code) {
        "queued" -> "서버 대기 중"
        "processing" -> "서버에서 생성 중"
        "ready" -> "3D 결과 준비 완료"
        "partial" -> "부분 완료 · 3D 복원 미완료"
        "failed" -> "생성 실패 · 원본 사진 보존"
        "deleting" -> "결과 삭제 대기"
        else -> "기기 저장 중"
    }
    /** 결과 파일명이 서버가 승인한 확장자인지 검증. */
    fun allowedArtifact(name: String): Boolean =
        name.isNotBlank() && !name.contains('/') && !name.contains('\\') &&
            (name.endsWith(".jpg") || name.endsWith(".gif") || name.endsWith(".glb"))
}
