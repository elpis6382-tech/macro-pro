using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Text;
using System.Web.Script.Serialization;

namespace KeyMacroPro
{
    // 실행 한 번의 기록
    public class RunRec
    {
        public string At = "";        // 시작 시각 yyyy-MM-dd HH:mm:ss
        public string Name = "";
        public int Kind;              // 0 매크로 1 과녁
        public double Sec;            // 걸린 시간
        public int Passes;            // 바퀴(반복) 수
        public int Finds, Misses;     // 찾기 동작에서 찾은/못 찾은 횟수
        public int Res;               // 0 끝까지 1 직접 멈춤 2 조건으로 멈춤 3 문제(오류)
        public string Detail = "";
        public string Shot = "";      // 멈춘 순간 화면 사진 (logs 폴더 안 파일 이름)

        public DateTime Time { get { DateTime t; return DateTime.TryParse(At, out t) ? t : DateTime.MinValue; } }
    }

    static class RunLog
    {
        const int MaxItems = 500, MaxShots = 60;
        static List<RunRec> items;
        static readonly object lk = new object();
        public static event Action Added;

        public static string Dir
        {
            get
            {
                string d = Path.Combine(Store.Dir, "logs");
                try { Directory.CreateDirectory(d); } catch { }
                return d;
            }
        }
        static string FilePath { get { return Path.Combine(Dir, "runs.json"); } }

        static void Load()
        {
            if (items != null) return;
            items = new List<RunRec>();
            try
            {
                if (File.Exists(FilePath))
                {
                    var l = new JavaScriptSerializer { MaxJsonLength = int.MaxValue }.Deserialize<List<RunRec>>(File.ReadAllText(FilePath, Encoding.UTF8));
                    if (l != null) items = l;
                }
            }
            catch (Exception ex) { Log.Write("실행 기록 불러오기", ex); }
        }

        static void Save()
        {
            try
            {
                string tmp = FilePath + ".tmp";
                File.WriteAllText(tmp, new JavaScriptSerializer { MaxJsonLength = int.MaxValue }.Serialize(items), Encoding.UTF8);
                if (File.Exists(FilePath)) File.Replace(tmp, FilePath, null); else File.Move(tmp, FilePath);
            }
            catch (Exception ex) { Log.Write("실행 기록 저장", ex); }
        }

        public static List<RunRec> All() { lock (lk) { Load(); return new List<RunRec>(items); } }

        public static void Add(RunRec r)
        {
            lock (lk)
            {
                Load();
                items.Add(r);
                if (items.Count > MaxItems) items.RemoveRange(0, items.Count - MaxItems);
                Save();
            }
            var h = Added; if (h != null) try { h(); } catch { }
        }

        public static void Clear()
        {
            lock (lk)
            {
                Load();
                items.Clear();
                Save();
                try { foreach (var f in Directory.GetFiles(Dir, "shot_*.jpg")) File.Delete(f); } catch { }
            }
            var h = Added; if (h != null) try { h(); } catch { }
        }

        // 지금 화면 사진 (멈춘 순간). 파일 이름 반환, 실패하면 ""
        public static string Shot()
        {
            try
            {
                var area = Finder.Screen();
                using (var full = Finder.Capture(area))
                {
                    double k = Math.Min(1.0, 1600.0 / Math.Max(1, area.Width));
                    using (var small = new Bitmap(Math.Max(1, (int)(area.Width * k)), Math.Max(1, (int)(area.Height * k))))
                    {
                        using (var g = Graphics.FromImage(small))
                        {
                            g.InterpolationMode = InterpolationMode.HighQualityBilinear;
                            g.DrawImage(full, 0, 0, small.Width, small.Height);
                            // 마우스 위치 표시
                            var c = Native.Cursor();
                            float cx = (float)((c.X - area.X) * k), cy = (float)((c.Y - area.Y) * k);
                            g.SmoothingMode = SmoothingMode.AntiAlias;
                            using (var p = new Pen(Color.FromArgb(229, 57, 53), 3)) g.DrawEllipse(p, cx - 14, cy - 14, 28, 28);
                        }
                        string name = "shot_" + DateTime.Now.ToString("yyyyMMdd_HHmmss_fff") + ".jpg";
                        var enc = ImageCodecInfo.GetImageEncoders().First(e => e.MimeType == "image/jpeg");
                        var ps = new EncoderParameters(1); ps.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, 82L);
                        small.Save(Path.Combine(Dir, name), enc, ps);
                        Prune();
                        return name;
                    }
                }
            }
            catch (Exception ex) { Log.Write("실행 기록 사진", ex); return ""; }
        }

        static void Prune()
        {
            try
            {
                var fs = Directory.GetFiles(Dir, "shot_*.jpg").OrderBy(f => f).ToList();
                for (int i = 0; i < fs.Count - MaxShots; i++) File.Delete(fs[i]);
            }
            catch { }
        }

        public static string ShotPath(RunRec r) { return string.IsNullOrEmpty(r.Shot) ? "" : Path.Combine(Dir, r.Shot); }

        public static string ResName(int r)
        {
            switch (r) { case 0: return "끝까지 함"; case 1: return "직접 멈춤"; case 2: return "조건으로 멈춤"; default: return "문제로 멈춤"; }
        }

        public static string Dur(double sec)
        {
            var t = TimeSpan.FromSeconds(Math.Max(0, sec));
            if (t.TotalHours >= 1) return (int)t.TotalHours + "시간 " + t.Minutes + "분";
            if (t.TotalMinutes >= 1) return t.Minutes + "분 " + t.Seconds + "초";
            return sec < 10 ? sec.ToString("0.0") + "초" : (int)sec + "초";
        }
    }
}
