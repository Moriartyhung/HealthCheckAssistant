package com.healthcheck.patient.integrated

import org.junit.Assert.assertEquals
import org.junit.Test

/** V2.2: the patient reads pending exams in the order they will happen, not in exam-catalogue order. */
class ExamOrderTest {
    private fun exam(name: String, state: String, start: Int?, done: Int? = null) =
        MobileExam("T-$name", "E-$name", name, state, null, null, start, start?.plus(300), done)

    @Test fun pendingExamsFollowThePlannedStartAndUnplannedOnesStayLast() {
        val exams = listOf(exam("抽血", "PLANNED", 180), exam("視力", "PLANNED", 705), exam("骨密度", "PLANNED", null),
            exam("尿液", "PLANNED", 0), exam("血壓", "COMPLETED", 0, 120))
        assertEquals(listOf("尿液", "抽血", "視力", "骨密度"), pendingInPlanOrder(exams).map { it.examName })
    }

    @Test fun completedExamsFollowTheirCompletionTime() {
        val exams = listOf(exam("視力", "COMPLETED", 600, 900), exam("尿液", "COMPLETED", 0, 180), exam("抽血", "PLANNED", 300))
        assertEquals(listOf("尿液", "視力"), completedInOrder(exams).map { it.examName })
        assertEquals(emptyList<MobileExam>(), pendingInPlanOrder(null))
    }
}
