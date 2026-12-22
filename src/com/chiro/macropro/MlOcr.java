package com.chiro.macropro;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

// 폰 안에서 글자 읽기 (구글 ML Kit 한국어·영어, 인터넷 없이 동작). 메인 스레드에서 부르면 안 됨
final class MlOcr {
    private static TextRecognizer rec;

    static synchronized List<Ocr.Word> read(Shot s, Rect area) throws Exception {
        if (rec == null) rec = TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
        int w = area.width(), h = area.height();
        List<Ocr.Word> out = new ArrayList<>();
        if (w < 4 || h < 4) return out;
        // 좁은 영역은 글자가 작으니 2배로 키워서 읽기, 너무 작으면 둘레를 채움 (32픽셀 이상이어야 함)
        int k = (long) w * h <= 700L * 400L ? 2 : 1;
        Bitmap cut = Bitmap.createBitmap(s.px, area.top * s.w + area.left, s.w, w, h, Bitmap.Config.ARGB_8888);
        Bitmap in = Bitmap.createBitmap(Math.max(48, w * k), Math.max(48, h * k), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(in);
        c.drawColor(0xFF000000 | s.px[area.top * s.w + area.left]);
        c.drawBitmap(cut, null, new Rect(0, 0, w * k, h * k), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        try {
            Text t = Tasks.await(rec.process(InputImage.fromBitmap(in, 0)), 15, TimeUnit.SECONDS);
            int line = 0;
            for (Text.TextBlock b : t.getTextBlocks()) for (Text.Line l : b.getLines()) {
                for (Text.Element e : l.getElements()) {
                    Rect r = e.getBoundingBox();
                    if (r == null) continue;
                    out.add(new Ocr.Word(e.getText(), new Rect(area.left + r.left / k, area.top + r.top / k, area.left + r.right / k, area.top + r.bottom / k), line));
                }
                line++;
            }
        } finally { cut.recycle(); in.recycle(); }
        return out;
    }
}
