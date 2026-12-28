package com.mymoneytracker.core

import com.mymoneytracker.core.goals.GoalCalculator
import com.mymoneytracker.core.goals.GoalUnit
import com.mymoneytracker.core.model.SavingsGoalGroup
import com.mymoneytracker.core.model.GoalType
import com.mymoneytracker.core.model.SavingsAccount
import com.mymoneytracker.core.model.SavingsGoal
import com.mymoneytracker.core.model.SavingsSubAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GoalCalculatorTest {
    private val today = LocalDate.of(2026, 10, 8)

    /** 목표를 만든 시각 (2026-10-01 서울). */
    private val created = LocalDate.of(2026, 10, 1).atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli()

    @Test
    fun legacyRecurringGoalAdvancesUntilCreation() {
        // 예전 버전처럼 "지난 지출일"을 넣어 만든 목표: 만든 날 이후의 첫 날짜
        val goal = SavingsGoal(accountId = "a", name = "휴대폰", type = GoalType.RECURRING, amount = 2_000_000.0,
            dueDate = LocalDate.of(2023, 4, 8), intervalMonths = 24, createdAt = created)
        assertEquals(LocalDate.of(2027, 4, 8), GoalCalculator.nextDueDate(goal, today))
        // 당일은 아직 지나지 않은 것으로 본다
        assertEquals(LocalDate.of(2026, 10, 1), GoalCalculator.nextDueDate(goal.copy(dueDate = LocalDate.of(2026, 10, 1)), today))
    }

    @Test
    fun recurringGoalDoesNotAdvanceWithoutSpending() {
        // 만든 뒤에 지난 예정일은 넘기지 않는다 → 예정일 지남
        val goal = SavingsGoal(id = "g", accountId = "a", name = "휴대폰", type = GoalType.RECURRING, amount = 300.0,
            dueDate = LocalDate.of(2026, 10, 5), intervalMonths = 24, createdAt = created)
        assertEquals(LocalDate.of(2026, 10, 5), GoalCalculator.nextDueDate(goal, today))
        val account = SavingsAccount(id = "a", name = "지출", subAccounts = listOf(SavingsSubAccount("CMA", balance = 100.0)))
        val g = GoalCalculator.summarize(account, listOf(goal), today).goals.single()
        assertTrue(g.overdue)
    }

    @Test
    fun spendingRestartsInterval() {
        val goal = SavingsGoal(id = "g", accountId = "a", name = "노트북", type = GoalType.RECURRING, amount = 4_000_000.0,
            dueDate = LocalDate.of(2029, 1, 15), intervalMonths = 48, createdAt = created)
        val spent = GoalCalculator.recordSpending(goal, LocalDate.of(2026, 10, 20))
        assertEquals(LocalDate.of(2030, 10, 20), spent.dueDate)
        assertEquals(LocalDate.of(2026, 10, 20), spent.lastSpentDate)
        assertEquals(LocalDate.of(2030, 10, 20), GoalCalculator.nextDueDate(spent, today))
        val again = GoalCalculator.recordSpending(spent, LocalDate.of(2030, 9, 1))
        assertEquals(listOf(LocalDate.of(2026, 10, 20), LocalDate.of(2030, 9, 1)), again.spentDates)
        assertEquals(LocalDate.of(2034, 9, 1), again.dueDate)
    }

    @Test
    fun monthsUntilCountsContributions() {
        assertEquals(6, GoalCalculator.monthsUntil(today, LocalDate.of(2027, 4, 8)))
        assertEquals(6, GoalCalculator.monthsUntil(today, LocalDate.of(2027, 4, 1)))
        assertEquals(1, GoalCalculator.monthsUntil(today, today.plusDays(3)))
        assertEquals(0, GoalCalculator.monthsUntil(today, today))
        assertEquals(24, GoalCalculator.monthsUntil(today, LocalDate.of(2028, 10, 8)))
    }

    @Test
    fun monthlyPaymentMatchesSpecExample() {
        val r = GoalCalculator.monthlyRate(0.035)
        assertEquals(273_540.0, GoalCalculator.monthlyPayment(10_000_000.0, 3_000_000.0, 24, r), 1.0)
        assertEquals(291_666.67, GoalCalculator.monthlyPayment(10_000_000.0, 3_000_000.0, 24, 0.0), 0.01)
        assertEquals(0.0, GoalCalculator.monthlyPayment(100.0, 200.0, 5, r), 1e-9)
    }

    @Test
    fun allocatesNearestGoalFirst() {
        val account = SavingsAccount(
            id = "a", name = "IT기기금", annualRate = 0.035,
            subAccounts = listOf(SavingsSubAccount("CMA", balance = 300_000.0), SavingsSubAccount("채권", balance = 200_000.0)),
        )
        val laptop = SavingsGoal(id = "l", accountId = "a", name = "노트북", amount = 10_000_000.0,
            dueDate = LocalDate.of(2028, 10, 8), createdAt = created)
        val phone = SavingsGoal(id = "p", accountId = "a", name = "휴대폰", type = GoalType.RECURRING,
            amount = 2_000_000.0, dueDate = LocalDate.of(2025, 4, 8), intervalMonths = 24, createdAt = created + 1)
        val summary = GoalCalculator.summarize(account, listOf(laptop, phone), today)

        assertEquals(500_000.0, account.balance, 1e-9)
        assertEquals(listOf("p", "l"), summary.goals.map { it.goal.id })
        val p = summary.goals[0]
        val l = summary.goals[1]
        assertEquals(500_000.0, p.allocated, 1e-9)
        assertEquals(0.25, p.achievedRate, 1e-9)
        assertEquals(246_776.0, p.monthlyPayment, 1.0)
        assertEquals(0.0, l.allocated, 1e-9)
        assertEquals(403_075.0, l.monthlyPayment, 1.0)
        assertEquals(649_851.0, summary.totalMonthlyPayment, 2.0)
        assertEquals(0.0, summary.unallocated, 1e-9)
    }

    @Test
    fun overdueOneTimeGoalNeedsRemainingNow() {
        val account = SavingsAccount(id = "a", name = "지출", subAccounts = listOf(SavingsSubAccount("CMA", balance = 100.0)))
        val goal = SavingsGoal(accountId = "a", name = "여행", amount = 300.0, dueDate = today.minusDays(1))
        val g = GoalCalculator.summarize(account, listOf(goal), today).goals.single()
        assertTrue(g.overdue)
        assertEquals(200.0, g.monthlyPayment, 1e-9)
    }

    @Test
    fun sameDayGoalsShareByAmount() {
        val account = SavingsAccount(id = "a", name = "IT", subAccounts = listOf(SavingsSubAccount("CMA", balance = 300_000.0)))
        val due = LocalDate.of(2028, 11, 30)
        val a = SavingsGoal(id = "a1", accountId = "a", name = "PC", amount = 2_000_000.0, dueDate = due, createdAt = created)
        val b = SavingsGoal(id = "b1", accountId = "a", name = "NAS", amount = 1_000_000.0, dueDate = due, createdAt = created + 1)
        val goals = GoalCalculator.summarize(account, listOf(a, b), today).goals.associateBy { it.goal.id }
        assertEquals(200_000.0, goals.getValue("a1").allocated, 1e-6)
        assertEquals(100_000.0, goals.getValue("b1").allocated, 1e-6)
    }

    @Test
    fun combinedGroupIsOneGoal() {
        val account = SavingsAccount(id = "a", name = "IT", annualRate = 0.03, subAccounts = listOf(SavingsSubAccount("CMA", balance = 900_000.0)))
        val group = SavingsGoalGroup(id = "grp", accountId = "a", name = "IT 세트", dueDate = LocalDate.of(2028, 11, 30), createdAt = created)
        val pc = SavingsGoal(id = "pc", accountId = "a", name = "PC", amount = 6_000_000.0, dueDate = LocalDate.of(2028, 11, 30), createdAt = created, groupId = "grp")
        val nas = SavingsGoal(id = "nas", accountId = "a", name = "NAS", amount = 3_000_000.0, dueDate = LocalDate.of(2027, 1, 1), createdAt = created, groupId = "grp")
        val phone = SavingsGoal(id = "ph", accountId = "a", name = "휴대폰", amount = 1_000_000.0, dueDate = LocalDate.of(2029, 1, 1), createdAt = created)
        val summary = GoalCalculator.summarize(account, listOf(pc, nas, phone), today, listOf(group))

        // 그룹이 먼저(2028-11-30), NAS 의 원래 날짜(2027-01-01)는 쓰지 않는다
        val unit = summary.units.first() as GoalUnit.Group
        val combined = unit.combined!!
        assertEquals(9_000_000.0, combined.amount, 1e-6)
        assertEquals(900_000.0, combined.allocated, 1e-6)
        assertEquals(0.1, combined.achievedRate, 1e-9)
        val months = GoalCalculator.monthsUntil(today, LocalDate.of(2028, 11, 30))
        val expected = GoalCalculator.monthlyPayment(9_000_000.0, 900_000.0, months, GoalCalculator.monthlyRate(0.03))
        assertEquals(expected, combined.monthlyPayment, 1e-6)
        val byId = summary.goals.associateBy { it.goal.id }
        assertEquals(600_000.0, byId.getValue("pc").allocated, 1e-6)
        assertEquals(300_000.0, byId.getValue("nas").allocated, 1e-6)
        assertEquals(LocalDate.of(2028, 11, 30), byId.getValue("nas").nextDueDate)
        assertEquals(0.0, byId.getValue("ph").allocated, 1e-6)
        assertEquals(2, summary.units.size)

        // 개별 계산: 각자 원래 날짜 → NAS(2027-01-01) 가 먼저 채워진다
        val separate = GoalCalculator.summarize(account, listOf(pc, nas, phone), today, listOf(group.copy(combined = false)))
        val sepById = separate.goals.associateBy { it.goal.id }
        assertEquals(900_000.0, sepById.getValue("nas").allocated, 1e-6)
        assertEquals(0.0, sepById.getValue("pc").allocated, 1e-6)
        val sepUnit = separate.units.first { it is GoalUnit.Group } as GoalUnit.Group
        assertEquals(null, sepUnit.combined)
        assertEquals(listOf("nas", "pc"), sepUnit.members.map { it.goal.id })
    }

    @Test
    fun completedGoalsAreExcluded() {
        val account = SavingsAccount(id = "a", name = "IT", subAccounts = listOf(SavingsSubAccount("CMA", balance = 500.0)))
        val done = SavingsGoal(id = "d", accountId = "a", name = "모니터", amount = 400.0, dueDate = today.plusMonths(1),
            createdAt = created, completedDate = today)
        val next = SavingsGoal(id = "n", accountId = "a", name = "키보드", amount = 300.0, dueDate = today.plusMonths(2), createdAt = created)
        val summary = GoalCalculator.summarize(account, listOf(done, next), today)
        assertEquals(listOf("n"), summary.goals.map { it.goal.id })
        assertEquals(300.0, summary.goals.single().allocated, 1e-9)
        assertEquals(listOf("d"), summary.completed.map { it.id })
    }

    // ---------------------------------------------------------------- 구독 (v2.19, 웹 goals.test.ts 와 같은 케이스)

    @Test
    fun subscriptionsPayMonthlyWithoutAllocation() {
        val account = SavingsAccount(id = "a", name = "IT", subAccounts = listOf(SavingsSubAccount("CMA", balance = 1_000_000.0)))
        val goals = listOf(
            SavingsGoal(id = "one", accountId = "a", name = "노트북", amount = 3_000_000.0, dueDate = LocalDate.of(2027, 4, 8)),
            SavingsGoal(id = "sub", accountId = "a", name = "노트북 구독", type = GoalType.SUBSCRIPTION, amount = 120_000.0,
                dueDate = LocalDate.of(2026, 8, 15), intervalMonths = 48),
            SavingsGoal(id = "future", accountId = "a", name = "태블릿 구독", type = GoalType.SUBSCRIPTION, amount = 50_000.0,
                dueDate = LocalDate.of(2027, 1, 10), intervalMonths = 12),
            SavingsGoal(id = "endless", accountId = "a", name = "OTT", type = GoalType.SUBSCRIPTION, amount = 17_000.0,
                dueDate = LocalDate.of(2025, 5, 3), intervalMonths = 0),
            SavingsGoal(id = "done", accountId = "a", name = "끝난 구독", type = GoalType.SUBSCRIPTION, amount = 10_000.0,
                dueDate = LocalDate.of(2025, 1, 20), intervalMonths = 12),
        )
        val summary = GoalCalculator.summarize(account, goals, today)
        // 구독은 잔액 배분에서 빠진다 → 1회성 목표가 잔액을 다 받는다
        val one = summary.goals.single { it.goal.id == "one" }
        assertEquals(1_000_000.0, one.allocated, 1e-6)
        assertEquals(2_000_000.0 / 6, one.monthlyPayment, 1e-6)
        assertEquals(listOf("sub", "endless", "future", "one"), summary.goals.map { it.goal.id })
        val sub = summary.goals.single { it.goal.id == "sub" }
        assertEquals(LocalDate.of(2026, 10, 15), sub.nextDueDate)
        assertEquals(120_000.0, sub.monthlyPayment, 1e-9)
        assertEquals(0.0, sub.allocated, 1e-9)
        val s = sub.subscription!!
        assertTrue(s.active)
        assertEquals(2, s.paid)
        assertEquals(46, s.paymentsLeft)
        assertEquals(LocalDate.of(2030, 7, 15), s.lastDate)
        assertEquals(5_520_000.0, s.remainingTotal!!, 1e-6)
        // 시작 전 달은 0원
        val future = summary.goals.single { it.goal.id == "future" }
        assertEquals(0.0, future.monthlyPayment, 1e-9)
        assertEquals(false, future.subscription!!.active)
        assertEquals(12, future.subscription!!.paymentsLeft)
        // 끝 없음: 남은 횟수·마지막 날 없음
        val endless = summary.goals.single { it.goal.id == "endless" }.subscription!!
        assertEquals(null, endless.paymentsLeft)
        assertEquals(null, endless.lastDate)
        assertEquals(18, endless.paid)
        assertEquals(LocalDate.of(2026, 11, 3), summary.goals.single { it.goal.id == "endless" }.nextDueDate)
        // 이번 달 넣을 금액 = 1회성 + 구독 중인 달의 월 금액, 목표 금액 합계에는 구독을 넣지 않는다
        assertEquals(2_000_000.0 / 6 + 120_000 + 17_000, summary.totalMonthlyPayment, 1e-6)
        assertEquals(3_000_000.0, summary.totalGoalAmount, 1e-9)
        // 기간이 끝난 구독은 완료한 목표로
        assertEquals(listOf("done"), summary.completed.map { it.id })
    }

    @Test
    fun subscriptionPaymentTodayIsStillLeft() {
        val goal = SavingsGoal(id = "s", accountId = "a", name = "구독", type = GoalType.SUBSCRIPTION, amount = 1_000.0,
            dueDate = today, intervalMonths = 3)
        val s = GoalCalculator.subscriptionStatus(goal, today)
        assertEquals(0, s.paid)
        assertEquals(3, s.paymentsLeft)
        assertEquals(today, GoalCalculator.subscriptionNextDate(goal, today))
        assertEquals(LocalDate.of(2026, 12, 8), s.lastDate)
        // 마지막 결제일의 달까지는 끝나지 않았다
        assertEquals(false, GoalCalculator.subscriptionEnded(goal, LocalDate.of(2026, 12, 31)))
        assertEquals(true, GoalCalculator.subscriptionEnded(goal, LocalDate.of(2027, 1, 1)))
    }

    // ---------------------------------------------------------------- 쉬는 목표 (v2.29, 웹 goals.test.ts 와 같은 케이스)

    @Test
    fun pausedGoalsAreLeftOutUntilResumeDate() {
        val account = SavingsAccount(id = "a", name = "IT", subAccounts = listOf(SavingsSubAccount("CMA", balance = 3_000_000.0)))
        val near = SavingsGoal(id = "near", accountId = "a", name = "노트북", amount = 2_000_000.0, dueDate = LocalDate.of(2028, 12, 1))
        val far = SavingsGoal(id = "far", accountId = "a", name = "차", amount = 12_000_000.0, dueDate = LocalDate.of(2034, 1, 1),
            paused = true, resumeDate = LocalDate.of(2029, 1, 1))
        val sub = SavingsGoal(id = "sub", accountId = "a", name = "OTT", type = GoalType.SUBSCRIPTION, amount = 17_000.0,
            dueDate = LocalDate.of(2025, 5, 3), intervalMonths = 0, paused = true)
        val summary = GoalCalculator.summarize(account, listOf(sub, far, near), today)
        assertEquals(listOf("near"), summary.goals.map { it.goal.id })
        assertEquals(1, summary.units.size)
        assertEquals(0.0, summary.totalMonthlyPayment, 1e-9)
        assertEquals(2_000_000.0, summary.totalGoalAmount, 1e-9)
        assertEquals(1_000_000.0, summary.unallocated, 1e-6)
        // 시작할 날이 있는 목표 먼저. 2029-01-01 부터 60개월 → 월 20만원, 구독은 월 금액
        assertEquals(listOf("far", "sub"), summary.paused.map { it.goal.id })
        assertEquals(200_000.0, summary.paused[0].expectedMonthly, 1e-6)
        assertEquals(17_000.0, summary.paused[1].expectedMonthly, 1e-9)

        // 시작할 날 하루 전까지 쉬고, 당일부터 저절로 다시 계산한다
        assertEquals(true, far.isPaused(LocalDate.of(2028, 12, 31)))
        assertEquals(false, far.isPaused(LocalDate.of(2029, 1, 1)))
        val resumed = GoalCalculator.summarize(account.copy(subAccounts = emptyList()), listOf(far), LocalDate.of(2029, 1, 1))
        assertEquals(200_000.0, resumed.totalMonthlyPayment, 1e-6)
        assertTrue(resumed.paused.isEmpty())
    }

    @Test
    fun groupCountsOnlyMembersNotPaused() {
        val account = SavingsAccount(id = "a", name = "IT")
        val group = SavingsGoalGroup(id = "grp", accountId = "a", name = "IT 세트", dueDate = LocalDate.of(2027, 10, 8), createdAt = created)
        val pc = SavingsGoal(id = "pc", accountId = "a", name = "PC", amount = 6_000_000.0, dueDate = LocalDate.of(2028, 11, 30), groupId = "grp")
        val nas = SavingsGoal(id = "nas", accountId = "a", name = "NAS", amount = 3_000_000.0, dueDate = LocalDate.of(2030, 1, 1), groupId = "grp", paused = true)
        val summary = GoalCalculator.summarize(account, listOf(pc, nas), today, listOf(group))
        assertEquals(6_000_000.0, (summary.units.single() as GoalUnit.Group).combined!!.amount, 1e-9)
        assertEquals(500_000.0, summary.totalMonthlyPayment, 1e-6)
        // 쉬는 목표의 예상 금액은 그룹 날짜 기준 (12개월)
        assertEquals("grp", summary.paused.single().group?.id)
        assertEquals(250_000.0, summary.paused.single().expectedMonthly, 1e-6)
        // 모두 쉬면 그룹 칸이 없다
        assertTrue(GoalCalculator.summarize(account, listOf(pc.copy(paused = true), nas), today, listOf(group)).units.isEmpty())
    }

    @Test
    fun completedOrEndedGoalsAreNotPaused() {
        val account = SavingsAccount(id = "a", name = "IT")
        val done = SavingsGoal(id = "d", accountId = "a", name = "모니터", amount = 400.0, dueDate = today.plusMonths(1), completedDate = today, paused = true)
        val ended = SavingsGoal(id = "e", accountId = "a", name = "끝난 구독", type = GoalType.SUBSCRIPTION, amount = 10.0,
            dueDate = LocalDate.of(2025, 1, 20), intervalMonths = 12, paused = true)
        val summary = GoalCalculator.summarize(account, listOf(done, ended), today)
        assertTrue(summary.paused.isEmpty())
        assertEquals(setOf("d", "e"), summary.completed.map { it.id }.toSet())
    }
}
