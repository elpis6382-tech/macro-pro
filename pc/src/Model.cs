using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace KeyMacroPro
{
    // 동작 종류
    public static class T
    {
        public const string Key = "key", Text = "text", Click = "click", Move = "move", Drag = "drag", Wheel = "wheel",
            Delay = "delay", Color = "color", Image = "image", Label = "label", Goto = "goto", LoopStart = "loop",
            LoopEnd = "loopend", Call = "call", Run = "run", Window = "window", BgKey = "bgkey", BgClick = "bgclick",
            Sound = "sound", Stop = "stop", Comment = "comment", Ocr = "ocr";

        public static readonly string[][] Groups = {
            new[]{"키보드", Key, Text, BgKey},
            new[]{"마우스", Click, Move, Drag, Wheel, BgClick},
            new[]{"대기·조건", Delay, Color, Image, Ocr, Window},
            new[]{"흐름", LoopStart, LoopEnd, Label, Goto, Call, Stop},
            new[]{"기타", Run, Sound, Comment},
        };

        public static string Name(string t)
        {
            switch (t)
            {
                case Key: return "키 입력";
                case Text: return "글자 입력";
                case BgKey: return "백그라운드 키";
                case Click: return "마우스 클릭";
                case Move: return "마우스 이동";
                case Drag: return "드래그";
                case Wheel: return "휠 굴리기";
                case BgClick: return "백그라운드 클릭";
                case Delay: return "대기";
                case Color: return "색 찾기";
                case Image: return "이미지 찾기";
                case Ocr: return "글자 찾기";
                case Window: return "창 찾기·활성화";
                case LoopStart: return "반복 시작";
                case LoopEnd: return "반복 끝";
                case Label: return "라벨(표시)";
                case Goto: return "라벨로 이동";
                case Call: return "다른 매크로 실행";
                case Stop: return "매크로 정지";
                case Run: return "프로그램 실행";
                case Sound: return "소리·알림";
                case Comment: return "메모";
            }
            return t;
        }
    }

    public class Act
    {
        public string Type = T.Key;
        public int Vk;                // 키
        public bool Ctrl, Shift, Alt, Win;
        public int Mode;              // 키/클릭: 0 누르고떼기 1 누르기 2 떼기 3 더블클릭
        public int Btn;               // 0 왼쪽 1 오른쪽 2 가운데
        public int X = -1, Y = -1, X2 = -1, Y2 = -1; // -1 = 현재 위치
        public int Count = 1;
        public int Ms = 100, RandMs;  // 대기/이동시간, 랜덤 추가
        public string Text = "";
        public string Path = "";
        public string Win2 = "";      // 창 제목(일부)
        public int Rgb;               // 색 0xRRGGBB
        public int Tol = 10;          // 색 허용 오차
        public int Thr = 90;          // 이미지 일치율 %
        public int RX1 = -1, RY1 = -1, RX2 = -1, RY2 = -1; // 찾을 영역
        public int Timeout = 0;       // 기다릴 시간 ms (0 = 한 번만 확인)
        public bool ClickFound;       // 찾으면 그 위치 클릭
        public int OffX, OffY;        // 클릭 위치 보정
        public int OkDo, FailDo;      // 0 계속 1 라벨로 2 매크로 정지
        public string OkLabel = "", FailLabel = "";
        public int OkN = 1, FailN = 1;  // 몇 번째 찾았을 때 / 몇 번 연속 못 찾았을 때 위 동작 (1 = 매번)
        public int Match;             // 글자 찾기: 0 들어 있으면 1 줄 전체가 똑같으면
        public string Label = "";
        public bool Off;              // 이 줄 건너뛰기
        public string More = "";      // 그림 찾기: 더 넣은 그림들 (줄바꿈으로 나눔) — 이 중 하나라도 보이면 찾은 것

        // 그림 찾기에 쓰는 그림 전부 (첫 그림 + 더 넣은 그림)
        public List<string> Imgs()
        {
            var l = new List<string>();
            if (!string.IsNullOrEmpty(Path)) l.Add(Path);
            if (!string.IsNullOrEmpty(More)) foreach (var x0 in More.Split('\n')) { var x = x0.Trim(); if (x.Length > 0 && !l.Contains(x)) l.Add(x); }
            return l;
        }
        public void SetImgs(List<string> l)
        {
            Path = l.Count == 0 ? "" : l[0];
            More = l.Count <= 1 ? "" : string.Join("\n", l.GetRange(1, l.Count - 1));
        }

        public Act Clone()
        {
            var a = (Act)MemberwiseClone();
            return a;
        }
    }

    public class Macro
    {
        public string Name = "새 매크로";
        public bool Enabled = true;
        public int Vk;            // 시작 키 (0 = 없음)
        public bool Ctrl, Shift, Alt;
        public int KeyMode;       // 0 누르면 시작/다시 누르면 정지, 1 누르는 동안만, 2 누를 때마다 처음부터
        public int Repeat = 1;    // 0 = 무한
        public int Speed = 100;   // %
        public int RepeatDelay = 0; // 반복 사이 대기 ms
        public bool Together;     // 다른 매크로와 동시 실행
        public string OnlyWindow = ""; // 이 창일 때만
        public int Trig;          // 자동 시작: 0 없음 1 시간 2 색 3 이미지
        public string TrigTime = "09:00";
        public int TX = 0, TY = 0, TRgb = 0, TTol = 10;
        public string TPath = "";
        public int TThr = 90;
        public List<Act> Acts = new List<Act>();

        public Macro Clone()
        {
            var m = (Macro)MemberwiseClone();
            m.Acts = new List<Act>();
            foreach (var a in Acts) m.Acts.Add(a.Clone());
            return m;
        }
    }

    public class Settings
    {
        public int StopVk = (int)Keys.F12;
        public int RecVk = (int)Keys.F11;
        public int PickVk = (int)Keys.F8;
        public int ClickVk = (int)Keys.F6;
        public bool ScanCode = true;
        public bool TopMost = false;
        public bool Hud = true;
        public bool Tray = true;
        public bool RecMove = false;
        public bool RecDelay = true;
        public int RecFixedDelay = 50;
        public bool Watch = false;
        public int Accent = 0;  // 예전 버전 호환
        public int Theme = 0;   // 0 시스템 1 밝게 2 어둡게
        public int W = 1100, H = 720;
        // 연타
        public int AcKind = 0; // 0 마우스 1 키
        public int AcBtn = 0, AcVk = (int)Keys.Space;
        public int AcInterval = 100, AcRand = 0, AcCount = 0;
        public bool AcFixed = false; public int AcX = 0, AcY = 0;
        public bool AcHold = false;
        // 도구 막대 · 과녁 (폰 버전과 같은 방식)
        public bool BarOn = true;
        public int BarVk = (int)Keys.F7;        // 과녁 시작/정지
        public int BarLayout = 0;               // 0 세로 1 가로
        public int BarLevel = 0;                // 처음 열 때 0 전체 1 주요 2 시작만
        public int BarLook = 0;                 // 0 테두리 1 반투명
        public int BarSize = 40;                // 버튼 크기
        public int BarX = -1, BarY = -1;
        public int TargetSize = 34;
        public int TInterval = 100, TRand = 0, TJitter = 0;
        public int TStopMode = 0, TRepeat = 10, TSec = 60;   // 0 끌 때까지 1 횟수 2 시간
        public int TLoopDelay = 0, TStartDelay = 0;
        public bool TReturnMouse = false;
        public bool TRecWait = true;            // 녹화할 때 쉰 시간을 그대로 대기로
        public int PickDo = 1;                  // F8을 따로 누르면: 0 좌표만 복사 1 그 자리에 과녁 2 선택한 매크로에 클릭 추가
        public bool LogRuns = true;             // 실행 기록 남기기
        public bool KeepAwake = true;           // 실행 중 화면 꺼짐·절전 막기
        public int NotifyEnd = 1;               // 멈추면 알림: 0 끔 1 조건·문제로 멈출 때 2 끝날 때도
        public bool AutoUpdate = true;
        public int LastUpdateDay = 0;
    }

    public class Store
    {
        public Settings Settings = new Settings();
        public List<Macro> Macros = new List<Macro>();
        public List<Tgt> Cur = new List<Tgt>();       // 지금 화면의 과녁
        public string CurName = "";
        public List<TSet> Sets = new List<TSet>();    // 저장한 과녁 설정

        // 프로그램 폴더에 쓸 수 있으면 거기(예전과 같음), 막혀 있으면(랜섬웨어 보호·Program Files 등) 내 문서 쪽 AppData
        static string dir;
        public static string LastError = "";
        public static string Dir
        {
            get
            {
                if (dir != null) return dir;
                string exe = AppDomain.CurrentDomain.BaseDirectory;
                string app = System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "KeyMacroPRO");
                if (File.Exists(System.IO.Path.Combine(exe, "macros.json")) && CanWrite(exe)) return dir = exe;
                if (File.Exists(System.IO.Path.Combine(app, "macros.json"))) return dir = app;
                if (CanWrite(exe)) return dir = exe;
                try { Directory.CreateDirectory(app); } catch { }
                return dir = app;
            }
        }
        static bool CanWrite(string d)
        {
            try
            {
                string t = System.IO.Path.Combine(d, ".kmp_write_test");
                File.WriteAllText(t, "1"); File.Delete(t);
                return true;
            }
            catch { return false; }
        }
        public static string FilePath { get { return System.IO.Path.Combine(Dir, "macros.json"); } }
        public static string ImageDir
        {
            get
            {
                string d = System.IO.Path.Combine(Dir, "images");
                try { Directory.CreateDirectory(d); } catch { }
                return d;
            }
        }

        static JavaScriptSerializer Ser() { var s = new JavaScriptSerializer(); s.MaxJsonLength = int.MaxValue; return s; }

        public static Store Load(string path = null)
        {
            path = path ?? FilePath;
            try
            {
                if (File.Exists(path))
                {
                    var s = Ser().Deserialize<Store>(File.ReadAllText(path, Encoding.UTF8));
                    if (s != null)
                    {
                        if (s.Settings == null) s.Settings = new Settings();
                        if (s.Macros == null) s.Macros = new List<Macro>();
                        if (s.Cur == null) s.Cur = new List<Tgt>();
                        if (s.Sets == null) s.Sets = new List<TSet>();
                        foreach (var t in s.Sets) if (t.Tgts == null) t.Tgts = new List<Tgt>();
                        if (s.CurName == null) s.CurName = "";
                        foreach (var m in s.Macros) if (m.Acts == null) m.Acts = new List<Act>();
                        foreach (var m in s.Macros)
                        {
                            string first = null;
                            foreach (var a in m.Acts) if (a.Type == T.Label && !string.IsNullOrEmpty(a.Label)) { first = a.Label; break; }
                            if (first == null) continue;
                            foreach (var a in m.Acts)
                            {
                                if (a.OkDo == 1 && string.IsNullOrEmpty(a.OkLabel)) a.OkLabel = first;
                                if (a.FailDo == 1 && string.IsNullOrEmpty(a.FailLabel)) a.FailLabel = first;
                            }
                        }
                        return s;
                    }
                }
            }
            catch (Exception ex)
            {
                Log.Write("불러오기 실패 (" + path + ")", ex);
                // 덮어쓰기 전에 망가진 파일을 따로 남겨 둠
                try { BrokenFile = path + ".broken-" + DateTime.Now.ToString("yyyyMMdd-HHmmss"); File.Copy(path, BrokenFile, true); } catch { }
            }
            return Sample();
        }

        public void Save(string path = null)
        {
            path = path ?? FilePath;
            try
            {
                string tmp = path + ".tmp";
                File.WriteAllText(tmp, Ser().Serialize(this), Encoding.UTF8);
                if (File.Exists(path)) File.Replace(tmp, path, null); else File.Move(tmp, path);
                LastError = "";
            }
            catch (Exception ex)
            {
                LastError = ex.Message;
                Log.Write("저장 실패 (" + path + ")", ex);
                try { File.WriteAllText(path, Ser().Serialize(this), Encoding.UTF8); LastError = ""; } catch { }
            }
        }
        public bool SaveOk() { Save(); return LastError.Length == 0; }

        public static string BrokenFile;
        public static string ToJson(object o) { return Ser().Serialize(o); }
        public static List<Macro> MacrosFromJson(string s)
        {
            try
            {
                var st = Ser().Deserialize<Store>(s);
                if (st != null && st.Macros != null && st.Macros.Count > 0) return st.Macros;
            }
            catch { }
            try
            {
                var m = Ser().Deserialize<Macro>(s);
                if (m != null) return new List<Macro> { m };
            }
            catch { }
            return new List<Macro>();
        }

        static Store Sample()
        {
            var s = new Store();
            var m = new Macro { Name = "예시: 메모장에 인사", Vk = (int)Keys.F2, Repeat = 1 };
            m.Acts.Add(new Act { Type = T.Comment, Text = "F2를 누르면 실행돼요. 마음대로 고쳐 쓰세요." });
            m.Acts.Add(new Act { Type = T.Text, Text = "안녕하세요! 키 매크로 PRO 입니다." });
            m.Acts.Add(new Act { Type = T.Delay, Ms = 300 });
            m.Acts.Add(new Act { Type = T.Key, Vk = (int)Keys.Enter, Ms = 30 });
            s.Macros.Add(m);
            var m2 = new Macro { Name = "예시: 스페이스 5번", Vk = (int)Keys.F3, Repeat = 1 };
            m2.Acts.Add(new Act { Type = T.LoopStart, Count = 5 });
            m2.Acts.Add(new Act { Type = T.Key, Vk = (int)Keys.Space, Ms = 30 });
            m2.Acts.Add(new Act { Type = T.Delay, Ms = 200, RandMs = 50 });
            m2.Acts.Add(new Act { Type = T.LoopEnd });
            s.Macros.Add(m2);
            return s;
        }
    }

    // 오류 기록: 내 문서 쪽 AppData\KeyMacroPRO\error.log
    public static class Log
    {
        public static string FilePath
        {
            get
            {
                string d = System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "KeyMacroPRO");
                try { Directory.CreateDirectory(d); } catch { }
                return System.IO.Path.Combine(d, "error.log");
            }
        }
        public static void Write(string what, Exception ex)
        {
            try
            {
                var fi = new FileInfo(FilePath);
                if (fi.Exists && fi.Length > 512 * 1024) fi.Delete();
                File.AppendAllText(FilePath, DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + "  v" + typeof(Log).Assembly.GetName().Version + "  " + what + "\r\n" + (ex != null ? ex.ToString() : "") + "\r\n\r\n", Encoding.UTF8);
            }
            catch { }
        }
    }

    public static class KeyName
    {
        public static string Of(int vk, bool ctrl = false, bool shift = false, bool alt = false, bool win = false)
        {
            if (vk == 0) return "없음";
            var sb = new StringBuilder();
            if (ctrl) sb.Append("Ctrl+");
            if (shift) sb.Append("Shift+");
            if (alt) sb.Append("Alt+");
            if (win) sb.Append("Win+");
            sb.Append(Base(vk));
            return sb.ToString();
        }

        public static string Base(int vk)
        {
            Keys k = (Keys)vk;
            if (k >= Keys.D0 && k <= Keys.D9) return ((char)('0' + (vk - (int)Keys.D0))).ToString();
            if (k >= Keys.NumPad0 && k <= Keys.NumPad9) return "Num" + (vk - (int)Keys.NumPad0);
            switch (k)
            {
                case Keys.Return: return "Enter";
                case Keys.Escape: return "Esc";
                case Keys.Back: return "Backspace";
                case Keys.Space: return "Space";
                case Keys.Next: return "PageDown";
                case Keys.Prior: return "PageUp";
                case Keys.Capital: return "CapsLock";
                case Keys.Scroll: return "ScrollLock";
                case Keys.Snapshot: return "PrintScreen";
                case Keys.ControlKey: case Keys.LControlKey: return "Ctrl";
                case Keys.RControlKey: return "오른쪽 Ctrl";
                case Keys.ShiftKey: case Keys.LShiftKey: return "Shift";
                case Keys.RShiftKey: return "오른쪽 Shift";
                case Keys.Menu: case Keys.LMenu: return "Alt";
                case Keys.RMenu: return "오른쪽 Alt(한/영)";
                case Keys.LWin: case Keys.RWin: return "Win";
                case Keys.HanguelMode: return "한/영";
                case Keys.HanjaMode: return "한자";
                case Keys.Oemtilde: return "`";
                case Keys.OemMinus: return "-";
                case Keys.Oemplus: return "=";
                case Keys.OemOpenBrackets: return "[";
                case Keys.Oem6: return "]";
                case Keys.Oem5: return "\\";
                case Keys.Oem1: return ";";
                case Keys.Oem7: return "'";
                case Keys.Oemcomma: return ",";
                case Keys.OemPeriod: return ".";
                case Keys.OemQuestion: return "/";
                case Keys.Multiply: return "Num*";
                case Keys.Add: return "Num+";
                case Keys.Subtract: return "Num-";
                case Keys.Divide: return "Num/";
                case Keys.Decimal: return "Num.";
                case Keys.Up: return "↑";
                case Keys.Down: return "↓";
                case Keys.Left: return "←";
                case Keys.Right: return "→";
                case Keys.XButton1: return "마우스 뒤로";
                case Keys.XButton2: return "마우스 앞으로";
                case Keys.MButton: return "마우스 가운데";
            }
            return k.ToString();
        }

        public static string Btn(int b) { return b == 1 ? "오른쪽" : b == 2 ? "가운데" : "왼쪽"; }
    }
}
