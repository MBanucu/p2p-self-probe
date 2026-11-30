package org.phonelink.p2pprobe;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.view.inputmethod.EditorInfo;

import io.github.mbanucu.terminal.TerminalView;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/**
 * On-device checks for the read-only transcript pane.
 *
 * <p>These run after a real probe when the activity is started with
 * {@code --ez check true}. They exercise the pane, not a copy of it: the
 * read-only/no-IME state, the accessibility rows, a long detached run that
 * scrolls and holds the reader's row, selection copy through the row node's
 * action, and copy-all against the transcript and the file that was just
 * written. Results go to logcat and to {@code checks.txt}; the probe's
 * transcript and {@code result.txt} are never modified.
 */
final class TranscriptChecks {
    private static final String TAG = "P2PSelfTest";
    /** AAT's virtual row ids start at 100; scan enough to find every visible row. */
    private static final int ROW_SCAN_LIMIT = 300;
    private static final int HISTORY_LIMIT = 500;
    private static final int LONG_RUN_LINES = 300;

    private TranscriptChecks() {}

    static boolean copyToClipboard(Context context, CharSequence text) {
        ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
        if (clipboard == null) {
            return false;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("probe transcript", text));
        return true;
    }

    static void run(Activity activity, TerminalView view, CharSequence transcript, File dir) {
        StringBuilder report = new StringBuilder();
        int passed = 0;
        int total = 0;

        boolean readOnly = view.isReadOnly();
        passed += record(report, "read-only", readOnly, "isReadOnly=" + readOnly);
        total++;

        boolean textEditor = view.onCheckIsTextEditor();
        boolean hasConnection = view.onCreateInputConnection(new EditorInfo()) != null;
        boolean focusable = view.isFocusable();
        boolean noKeyboard = !textEditor && !hasConnection && !focusable;
        passed += record(report, "no keyboard", noKeyboard,
                "textEditor=" + textEditor + " inputConnection=" + hasConnection
                        + " focusable=" + focusable);
        total++;

        AccessibilityNodeProvider provider = view.getAccessibilityNodeProvider();
        int rows = 0;
        int firstRowId = -1;
        String firstRowText = null;
        if (provider != null) {
            for (int id = 0; id <= ROW_SCAN_LIMIT; id++) {
                AccessibilityNodeInfo node = provider.createAccessibilityNodeInfo(id);
                if (node == null) {
                    continue;
                }
                CharSequence className = node.getClassName();
                if (className == null
                        || !"android.widget.TextView".contentEquals(className)) {
                    continue;
                }
                CharSequence text = node.getText();
                if (text != null && text.length() > 0) {
                    rows++;
                    if (firstRowId < 0) {
                        firstRowId = id;
                        firstRowText = text.toString();
                    }
                }
            }
        }
        AccessibilityNodeInfo host = provider == null
                ? null : provider.createAccessibilityNodeInfo(View.NO_ID);
        int hostChildren = host == null ? 0 : host.getChildCount();
        boolean rowsOk = rows > 1 && hostChildren > 0 && firstRowText != null;
        passed += record(report, "a11y rows", rowsOk,
                "rows=" + rows + " hostChildren=" + hostChildren
                        + " firstRow=" + (firstRowText == null ? "-" : quote(firstRowText)));
        total++;

        boolean selected = false;
        boolean selectionCopied = false;
        String selection = null;
        if (provider != null && firstRowId >= 0) {
            AccessibilityNodeInfo row = provider.createAccessibilityNodeInfo(firstRowId);
            int selectAction = 0;
            if (row != null) {
                for (AccessibilityNodeInfo.AccessibilityAction action : row.getActionList()) {
                    CharSequence label = action.getLabel();
                    if (label != null && "Select this row".contentEquals(label)) {
                        selectAction = action.getId();
                        break;
                    }
                }
            }
            selected = selectAction != 0
                    && provider.performAction(firstRowId, selectAction, null);
            selectionCopied = selected && view.copySelection();
            if (selectionCopied) {
                selection = clipboardText(activity);
            }
        }
        boolean selectionOk = selectionCopied && selection != null
                && selection.length() > 0 && transcript.toString().contains(selection);
        passed += record(report, "selection copy", selectionOk,
                "selected=" + selected + " copied=" + selectionCopied
                        + " chars=" + (selection == null ? 0 : selection.length()));
        total++;
        view.clearSelection();

        TerminalView log = new TerminalView(activity);
        log.setReadOnly(true);
        log.setHistoryLimit(HISTORY_LIMIT);
        int width = Math.max(320, view.getWidth());
        int height = Math.max(480, view.getHeight());
        log.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        log.layout(0, 0, width, height);
        for (int i = 0; i < LONG_RUN_LINES; i++) {
            log.appendLine(String.format(Locale.US,
                    "long-run-%03d 0123456789abcdef", i));
        }
        String longText = log.screenText();
        boolean atBottom = log.scrollOffset() == 0 && log.isFollowingOutput();
        boolean kept = longText.contains("long-run-000")
                && longText.contains("long-run-299");
        dragAndRelease(log, width, height);
        int scrolled = log.scrollOffset();
        boolean paused = scrolled > 0 && !log.isFollowingOutput();
        log.appendLine("long-run-300 after the reader scrolled back");
        int afterAppend = log.scrollOffset();
        boolean held = afterAppend >= scrolled && !log.isFollowingOutput();
        cancelTouch(log);
        log.scrollToBottom();
        boolean resumed = log.scrollOffset() == 0 && log.isFollowingOutput();
        boolean longOk = atBottom && kept && paused && held && resumed;
        passed += record(report, "long run scrolls", longOk,
                "atBottom=" + atBottom + " kept=" + kept + " offset=" + scrolled
                        + " paused=" + paused + " afterAppend=" + afterAppend
                        + " held=" + held + " resumed=" + resumed);
        total++;

        boolean copied = copyToClipboard(activity, transcript);
        String copy = clipboardText(activity);
        boolean copyOk = copied && copy != null && transcript.toString().equals(copy);
        passed += record(report, "copy all equals transcript", copyOk,
                "chars=" + (copy == null ? 0 : copy.length()));
        total++;

        File result = dir == null ? null : new File(dir, "result.txt");
        String fileText = result != null && result.isFile() ? read(result) : null;
        boolean tailOk = fileText != null && copy != null && copy.startsWith(fileText);
        passed += record(report, "copy all equals the file's tail", tailOk,
                fileText == null
                        ? "result.txt missing"
                        : "fileChars=" + fileText.length()
                                + " clipboardCoversFile=" + tailOk);
        total++;

        String summary = "CHECK RESULT " + passed + "/" + total + " checks passed";
        report.append(summary).append('\n');
        if (passed == total) {
            Log.i(TAG, summary);
        } else {
            Log.w(TAG, summary);
        }
        if (dir != null) {
            write(new File(dir, "checks.txt"), report.toString());
        }
    }

    private static int record(StringBuilder report, String name, boolean ok, String detail) {
        String line = "CHECK " + (ok ? "PASS" : "FAIL") + " " + name + ": " + detail;
        report.append(line).append('\n');
        if (ok) {
            Log.i(TAG, line);
        } else {
            Log.w(TAG, line);
        }
        return ok ? 1 : 0;
    }

    private static void dragAndRelease(TerminalView view, int width, int height) {
        long down = SystemClock.uptimeMillis();
        float x = width / 2f;
        float from = height * 0.2f;
        float to = height * 0.8f;
        dispatch(view, MotionEvent.obtain(down, down,
                MotionEvent.ACTION_DOWN, x, from, 0));
        dispatch(view, MotionEvent.obtain(down, down + 60,
                MotionEvent.ACTION_MOVE, x, to, 0));
        dispatch(view, MotionEvent.obtain(down, down + 120,
                MotionEvent.ACTION_UP, x, to, 0));
    }

    private static void cancelTouch(TerminalView view) {
        long now = SystemClock.uptimeMillis();
        dispatch(view, MotionEvent.obtain(now, now,
                MotionEvent.ACTION_DOWN, 1, 1, 0));
        dispatch(view, MotionEvent.obtain(now, now + 1,
                MotionEvent.ACTION_CANCEL, 1, 1, 0));
    }

    private static void dispatch(View view, MotionEvent event) {
        try {
            view.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static String clipboardText(Context context) {
        ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
        if (clipboard == null) {
            return null;
        }
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            return null;
        }
        CharSequence text = clip.getItemAt(0).getText();
        return text == null ? null : text.toString();
    }

    private static String read(File file) {
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException exc) {
            Log.w(TAG, "check read " + file + ": " + exc);
            return null;
        }
    }

    private static void write(File file, String text) {
        try {
            Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException exc) {
            Log.w(TAG, "check write " + file + ": " + exc);
        }
    }

    private static String quote(String text) {
        String cut = text.length() > 60 ? text.substring(0, 60) + "..." : text;
        return '"' + cut + '"';
    }
}
