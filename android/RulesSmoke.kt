import kr.lastore.spinshot.Rules

fun main() {
    var tests=0
    fun checkRule(ok: Boolean) { check(ok); tests++ }
    for (id in listOf("LK025", "A_B-C9", "2026", "Z")) checkRule(Rules.validObjectId(id))
    for (id in listOf("", ".", "../danger", "C:/", "bad name", "0\\abc", "A&B", "한글")) checkRule(!Rules.validObjectId(id))
    checkRule(Rules.taskError("상품명", "LK025") == null)
    checkRule(Rules.taskError("", "LK025") != null)
    checkRule(Rules.taskError("상품명", "../A") != null)
    checkRule(!Rules.canDraft(19)); checkRule(Rules.canDraft(20));checkRule(Rules.canDraft(60))
    checkRule(!Rules.canFinal(39));checkRule(Rules.canFinal(40));checkRule(Rules.canFinal(60))
    for (x in listOf("base","upper","damage","parts","front","right")) checkRule(x in Rules.photoKinds)
    for (x in listOf("LK025_model.glb","LK025_spin.gif","LK025_main.jpg")) checkRule(Rules.allowedArtifact(x))
    for (x in listOf("../secret.jpg","/etc/passwd","secret.txt","")) checkRule(!Rules.allowedArtifact(x))
    checkRule(Rules.displayStatus("partial").contains("부분"))
    checkRule(Rules.generationNotice("processing", false) == "3D 이미지 생성 중이니 기다려 주세요.")
    checkRule(Rules.generationNotice("queued", false)?.contains("대기 중") == true)
    checkRule(Rules.generationNotice(null, true)?.contains("전송") == true)
    checkRule(Rules.generationNotice("ready", false) == null)
    println("SpinShot Rules smoke tests: $tests passed")
}
