package dev.wristhar.demo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

final class MotionIcon extends View {
    static final int BLUE = 0xff8ab9ff;
    static final int MINT = 0xff62e2c0;
    static final int AMBER = 0xffffb76e;
    static final int PURPLE = 0xffcdadff;
    static final int INK = 0xfff4f7fc;
    static final int SUBTLE = 0xffadbcd0;
    static final int BACKGROUND = 0xff0a101a;
    static final int PANEL = 0xff151f2e;
    static final int INSET = 0xff213044;

    static int color(String state) {
        return switch (state) {
            case "서기", "비이동" -> BLUE;
            case "앉기", "걷기" -> MINT;
            case "눕기" -> PURPLE;
            case "기타 이동", "기타" -> AMBER;
            default -> SUBTLE;
        };
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path figure = new Path();
    private final Path object = new Path();
    private String state;
    private int tint;
    private float headX;
    private float headY;

    MotionIcon(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        show("보류");
    }

    private static void stroke(Path path, float x, float y, float... coordinates) {
        path.moveTo(x, y);
        for (int i = 0; i < coordinates.length; i += 2) {
            path.lineTo(coordinates[i], coordinates[i + 1]);
        }
    }

    void show(String value) {
        if (value.equals(state)) return;
        state = value;
        tint = color(value);
        figure.rewind();
        object.rewind();
        headX = 24;
        headY = 9;
        switch (state) {
            case "서기" -> {
                stroke(figure, 15, 27, 17, 17, 31, 17, 33, 27);
                stroke(figure, 24, 17, 24, 28);
                stroke(figure, 19, 41, 21, 28, 27, 28, 29, 41);
                stroke(object, 12, 44, 36, 44);
            }
            case "앉기" -> {
                headX = 18;
                stroke(figure, 18, 17, 18, 28, 31, 28, 32, 40, 37, 40);
                stroke(figure, 18, 17, 26, 22, 34, 22);
                stroke(object, 10, 21, 10, 34, 25, 34);
                stroke(object, 11, 34, 11, 42);
                stroke(object, 23, 34, 23, 42);
            }
            case "눕기" -> {
                headX = 10;
                headY = 22;
                stroke(figure, 18, 22, 29, 22, 40, 24);
                stroke(figure, 18, 22, 24, 16, 30, 19);
                stroke(object, 4, 16, 4, 31, 44, 31, 44, 36);
                stroke(object, 4, 31, 4, 36);
            }
            case "걷기" -> {
                headX = 27;
                stroke(figure, 24, 17, 21, 28, 31, 33, 36, 41);
                stroke(figure, 10, 41, 18, 36, 21, 28);
                stroke(figure, 10, 26, 16, 20, 24, 17, 31, 24, 39, 24);
            }
            case "비이동" -> {
                object.addCircle(24, 24, 18, Path.Direction.CW);
                stroke(figure, 19, 17, 19, 31);
                stroke(figure, 29, 17, 29, 31);
                headY = -1;
            }
            case "기타", "기타 이동" -> {
                stroke(figure, 12, 13, 23, 24, 12, 35);
                stroke(figure, 25, 13, 36, 24, 25, 35);
                headY = -1;
            }
            default -> {
                object.addCircle(24, 24, 18, Path.Direction.CW);
                stroke(figure, 17, 24, 31, 24);
                headY = -1;
            }
        }
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float scale = Math.min(getWidth(), getHeight()) / 48f;
        int save = canvas.save();
        canvas.translate((getWidth() - scale * 48) / 2f, (getHeight() - scale * 48) / 2f);
        canvas.scale(scale, scale);
        paint.setColor(tint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setAlpha(160);
        paint.setStrokeWidth(2.7f);
        canvas.drawPath(object, paint);
        paint.setAlpha(255);
        paint.setStrokeWidth(4.3f);
        canvas.drawPath(figure, paint);
        if (headY >= 0) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(headX, headY, 4.6f, paint);
        }
        canvas.restoreToCount(save);
    }
}
