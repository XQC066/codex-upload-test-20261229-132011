package local.qingdan;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class DailyDigestSummary {
    static final class Task {
        final String title;
        final boolean longTerm;
        final LocalDate dueDate;
        final LocalTime dueTime;
        final LocalDate planDate;
        final LocalTime planTime;

        Task(String title, boolean longTerm, LocalDate dueDate, LocalTime dueTime,
                LocalDate planDate, LocalTime planTime) {
            this.title = title;
            this.longTerm = longTerm;
            this.dueDate = dueDate;
            this.dueTime = dueTime;
            this.planDate = planDate;
            this.planTime = planTime;
        }

        private LocalTime timeToday(LocalDate today) {
            if (today.equals(dueDate) && dueTime != null) return dueTime;
            return today.equals(planDate) && planTime != null ? planTime : LocalTime.MAX;
        }
    }

    private static final int DISPLAY_COUNT = 2;
    private static final int MAX_TITLE_LENGTH = 25;
    private final List<Task> today = new ArrayList<>();
    private final List<Task> unplanned = new ArrayList<>();

    DailyDigestSummary(LocalDate date, Iterable<Task> tasks) {
        for (Task task : tasks) {
            if (date.equals(task.dueDate) || (!task.longTerm && date.equals(task.planDate))) {
                today.add(task);
            } else if (!task.longTerm && task.planDate == null
                && task.dueDate != null && task.dueDate.isAfter(date)) {
                unplanned.add(task);
            }
        }
        today.sort(Comparator.comparing(task -> task.timeToday(date)));
        unplanned.sort(Comparator.comparing((Task task) -> task.dueDate)
            .thenComparing(task -> task.dueTime, Comparator.nullsLast(Comparator.naturalOrder())));
    }

    boolean isEmpty() {
        return today.isEmpty() && unplanned.isEmpty();
    }

    String counts() {
        if (today.isEmpty()) return "未来未安排 " + unplanned.size() + " 项";
        if (unplanned.isEmpty()) return "今日待办 " + today.size() + " 项";
        return "今日待办 " + today.size() + " 项 · 未来未安排 " + unplanned.size() + " 项";
    }

    String detail() {
        StringBuilder result = new StringBuilder();
        append(result, "今日待办", today);
        append(result, "未来未安排", unplanned);
        return result.toString();
    }

    private void append(StringBuilder result, String heading, List<Task> tasks) {
        if (tasks.isEmpty()) return;
        if (result.length() != 0) result.append("\n\n");
        result.append(heading).append("（").append(tasks.size()).append(" 项）");
        for (int index = 0; index < Math.min(DISPLAY_COUNT, tasks.size()); index++) {
            result.append("\n• ").append(shortTitle(tasks.get(index).title));
        }
        if (tasks.size() > DISPLAY_COUNT) {
            result.append("\n另有 ").append(tasks.size() - DISPLAY_COUNT).append(" 项");
        }
    }

    private String shortTitle(String title) {
        String clean = title.replaceAll("\\s+", " ").trim();
        if (clean.codePointCount(0, clean.length()) <= MAX_TITLE_LENGTH) return clean;
        return clean.substring(0, clean.offsetByCodePoints(0, MAX_TITLE_LENGTH)) + "…";
    }
}
