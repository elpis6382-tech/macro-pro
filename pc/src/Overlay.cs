using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Drawing.Text;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace KeyMacroPro
{
    // ===================== 아이콘 (Material Design Icons, Apache-2.0) =====================
    static class Ico
    {
        static readonly Dictionary<string, Bitmap> raw = new Dictionary<string, Bitmap>();
        static readonly Dictionary<string, Bitmap> cache = new Dictionary<string, Bitmap>();

        static Bitmap Raw(string name)
        {
            Bitmap b;
            if (raw.TryGetValue(name, out b)) return b;
            try
            {
                var s = typeof(Ico).Assembly.GetManifestResourceStream("ico." + name + ".png");
                b = s != null ? new Bitmap(s) : null;
            }
            catch { b = null; }
            raw[name] = b;
            return b;
        }

        public static Bitmap Get(string name, Color c, int px)
        {
            string key = name + "|" + c.ToArgb() + "|" + px;
            Bitmap r;
            if (cache.TryGetValue(key, out r)) return r;
            var src = Raw(name);
            r = new Bitmap(Math.Max(1, px), Math.Max(1, px), PixelFormat.Format32bppArgb);
            if (src != null)
                using (var g = Graphics.FromImage(r))
                using (var ia = new ImageAttributes())
                {
                    g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                    g.PixelOffsetMode = PixelOffsetMode.HighQuality;
                    var cm = new ColorMatrix(new[] {
                        new float[] {0,0,0,0,0}, new float[] {0,0,0,0,0}, new float[] {0,0,0,0,0},
                        new float[] {0,0,0,c.A / 255f,0}, new float[] {c.R / 255f, c.G / 255f, c.B / 255f, 0, 1} });
                    ia.SetColorMatrix(cm);
                    g.DrawImage(src, new Rectangle(0, 0, px, px), 0, 0, src.Width, src.Height, GraphicsUnit.Pixel, ia);
                }
            cache[key] = r;
            return r;
        }
    }

    // ===================== 픽셀마다 투명도가 있는 창 =====================
    class LayeredForm : Form
    {
        [StructLayout(LayoutKind.Sequential)] struct LPt { public int X, Y; public LPt(int x, int y) { X = x; Y = y; } }
        [StructLayout(LayoutKind.Sequential)] struct LSz { public int W, H; public LSz(int w, int h) { W = w; H = h; } }
        [StructLayout(LayoutKind.Sequential, Pack = 1)] struct Blend { public byte Op, Flags, Alpha, Format; }
        [DllImport("user32.dll")] static extern bool UpdateLayeredWindow(IntPtr h, IntPtr dst, ref LPt pos, ref LSz size, IntPtr src, ref LPt srcPos, int key, ref Blend bl, int flags);
        [DllImport("gdi32.dll")] static extern IntPtr CreateCompatibleDC(IntPtr dc);
        [DllImport("gdi32.dll")] static extern IntPtr SelectObject(IntPtr dc, IntPtr o);
        [DllImport("gdi32.dll")] static extern bool DeleteObject(IntPtr o);
        [DllImport("gdi32.dll")] static extern bool DeleteDC(IntPtr dc);

        bool pass;
        public Rectangle Placed;

        public LayeredForm()
        {
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            StartPosition = FormStartPosition.Manual;
            TopMost = true;
        }
        protected override CreateParams CreateParams
        {
            get
            {
                var cp = base.CreateParams;
                cp.ExStyle |= 0x80000 | 0x80 | 0x08000000 | 0x8;
                if (pass) cp.ExStyle |= 0x20;
                return cp;
            }
        }
        protected override bool ShowWithoutActivation { get { return true; } }
        protected override void WndProc(ref Message m)
        {
            if (m.Msg == 0x21) { m.Result = (IntPtr)3; return; }   // 눌러도 다른 창의 포커스를 뺏지 않기
            base.WndProc(ref m);
        }

        // 켜면 클릭이 그대로 아래 창으로 감
        public void SetPass(bool on)
        {
            pass = on;
            if (!IsHandleCreated) return;
            int ex = Native.GetWindowLong(Handle, -20);
            ex = on ? ex | 0x20 : ex & ~0x20;
            Native.SetWindowLong(Handle, -20, ex);
        }

        public void Push(Bitmap bmp, Rectangle at)
        {
            if (!Native.IsWindows) return;
            IntPtr sdc = Native.GetDC(IntPtr.Zero), mem = CreateCompatibleDC(sdc), hb = IntPtr.Zero, old = IntPtr.Zero;
            try
            {
                hb = bmp.GetHbitmap(Color.FromArgb(0));
                old = SelectObject(mem, hb);
                var pos = new LPt(at.X, at.Y); var sz = new LSz(bmp.Width, bmp.Height); var sp = new LPt(0, 0);
                var bl = new Blend { Op = 0, Flags = 0, Alpha = 255, Format = 1 };
                UpdateLayeredWindow(Handle, sdc, ref pos, ref sz, mem, ref sp, 0, ref bl, 2);
                Placed = at;
            }
            catch { }
            finally
            {
                Native.ReleaseDC(IntPtr.Zero, sdc);
                if (hb != IntPtr.Zero) { SelectObject(mem, old); DeleteObject(hb); }
                DeleteDC(mem);
            }
        }
    }

    // ===================== 화면 위 번호 과녁 =====================
    class TargetOverlay : LayeredForm
    {
        public Func<List<Tgt>> List;
        public Settings S;
        public int Mode;              // 0 편집 1 실행 중 2 녹화
        public int Cur = -1;
        public List<Tgt> Marks = new List<Tgt>();
        public bool ShowMarks = true, Paused;
        public bool Dim;   // 프로그램 창을 쓰는 동안은 흐리게
        public event Action<int> EditTarget;
        public event Action<int, Point> MenuTarget;
        public event Action Moved;

        int dragIdx = -1, dragPart; Point dragStart, dragOrg, dragOrg2; bool dragMoved;
        readonly System.Diagnostics.Stopwatch lastDraw = System.Diagnostics.Stopwatch.StartNew();
        bool redrawPending;
        readonly Timer late = new Timer { Interval = 16 };

        public Bitmap LastFrame; public Rectangle LastBox;   // 윈도우가 아닐 때(테스트) 그린 결과
        public TargetOverlay()
        {
            late.Tick += (s, e) => { late.Stop(); if (redrawPending) Render(); };
        }

        int R { get { return Math.Max(Th.P(10), Th.P(S.TargetSize) / 2); } }

        public void Render()
        {
            redrawPending = false; lastDraw.Restart();
            var vs = SystemInformation.VirtualScreen;
            var list = Mode == 2 ? Marks : (List != null ? List() : null);
            Rectangle box;
            if (Mode == 2) box = vs;
            else
            {
                if (list == null || list.Count == 0) { if (Visible) Hide(); return; }
                box = Rectangle.Empty;
                int pad = R + Th.P(24);
                foreach (var t in list)
                {
                    box = Union(box, new Rectangle(t.X - pad, t.Y - pad, pad * 2, pad * 2));
                    if (t.Kind == 1) box = Union(box, new Rectangle(t.X2 - pad, t.Y2 - pad, pad * 2, pad * 2));
                }
                box.Intersect(vs);
                if (box.Width < 2 || box.Height < 2) { if (Visible) Hide(); return; }
            }
            using (var bmp = new Bitmap(box.Width, box.Height, PixelFormat.Format32bppArgb))
            {
                using (var g = Graphics.FromImage(bmp))
                {
                    g.SmoothingMode = SmoothingMode.AntiAlias;
                    g.TextRenderingHint = TextRenderingHint.AntiAliasGridFit;
                    g.Clear(Color.Transparent);
                    g.TranslateTransform(-box.X, -box.Y);
                    if (Mode == 2) DrawRec(g, vs);
                    else for (int i = 0; i < list.Count; i++) DrawTarget(g, list[i], i, Mode == 1 && i == Cur, 1f);
                }
                if (!Native.IsWindows) { if (LastFrame != null) LastFrame.Dispose(); LastFrame = (Bitmap)bmp.Clone(); LastBox = box; return; }
                if (!Visible) Show();
                Push(bmp, box);
            }
        }

        static Rectangle Union(Rectangle a, Rectangle b) { return a.IsEmpty ? b : Rectangle.Union(a, b); }

        void Later() { if (lastDraw.ElapsedMilliseconds >= 15) Render(); else { redrawPending = true; late.Start(); } }

        static Color A(Color c, int a) { return Color.FromArgb(a, c.R, c.G, c.B); }

        void DrawTarget(Graphics g, Tgt t, int i, bool active, float scale)
        {
            int r = (int)(R * scale);
            int alpha = t.Off ? 110 : 255;
            if (Dim && Mode == 0) alpha = alpha * 45 / 100;
            Color fg = A(Th.Text, alpha), halo = A(Th.Bg, Math.Min(alpha, 210));
            if (t.Kind == 1)
            {
                using (var p1 = new Pen(halo, Th.P(5))) { p1.StartCap = p1.EndCap = LineCap.Round; g.DrawLine(p1, t.X, t.Y, t.X2, t.Y2); }
                using (var p2 = new Pen(fg, Th.P(2))) { p2.DashStyle = DashStyle.Dash; g.DrawLine(p2, t.X, t.Y, t.X2, t.Y2); }
                int er = r * 7 / 10;
                Circle(g, t.X2, t.Y2, er, fg, halo, false);
                // 화살표
                double ang = Math.Atan2(t.Y2 - t.Y, t.X2 - t.X);
                float ax = (float)(t.X2 - Math.Cos(ang) * er), ay = (float)(t.Y2 - Math.Sin(ang) * er), hl = Th.P(10);
                var pts = new[] {
                    new PointF(ax, ay),
                    new PointF((float)(ax - Math.Cos(ang - 0.5) * hl), (float)(ay - Math.Sin(ang - 0.5) * hl)),
                    new PointF((float)(ax - Math.Cos(ang + 0.5) * hl), (float)(ay - Math.Sin(ang + 0.5) * hl)) };
                using (var b = new SolidBrush(fg)) g.FillPolygon(b, pts);
            }
            Circle(g, t.X, t.Y, r, fg, halo, active);
            // 가운데 표시와 번호
            string n = (i + 1).ToString();
            using (var f = new Font("Segoe UI", Math.Max(9f, r * 0.82f), FontStyle.Bold, GraphicsUnit.Pixel))
            using (var gp = new GraphicsPath())
            {
                var sf = new StringFormat { Alignment = StringAlignment.Center, LineAlignment = StringAlignment.Center };
                gp.AddString(n, f.FontFamily, (int)FontStyle.Bold, f.Size, new RectangleF(t.X - r, t.Y - r, r * 2, r * 2), sf);
                if (!active) using (var hp = new Pen(halo, Th.P(3))) { hp.LineJoin = LineJoin.Round; g.DrawPath(hp, gp); }
                using (var b = new SolidBrush(active ? A(Th.Bg, 255) : fg)) g.FillPath(b, gp);
            }
            // 기본이 아닌 설정은 아래에 짧게
            string tag = t.Kind == 1 ? "" : (t.Btn == 1 ? "오른쪽 " : t.Btn == 2 ? "가운데 " : "") + (t.Mode == 1 ? "더블" : t.Mode == 2 ? "길게" : "") + (t.Count > 1 ? " ×" + t.Count : "");
            if (t.Off) tag = "건너뜀";
            tag = tag.Trim();
            if (tag.Length > 0)
                using (var f = new Font("Malgun Gothic", Th.P(10), FontStyle.Bold, GraphicsUnit.Pixel))
                {
                    var sz = g.MeasureString(tag, f);
                    var rr = new RectangleF(t.X - sz.Width / 2 - Th.P(4), t.Y + r + Th.P(3), sz.Width + Th.P(8), sz.Height + Th.P(1));
                    using (var p = Th.Round(rr, Th.P(4))) using (var b = new SolidBrush(halo)) g.FillPath(b, p);
                    using (var b = new SolidBrush(fg)) g.DrawString(tag, f, b, rr.X + Th.P(4), rr.Y);
                }
        }

        static void Circle(Graphics g, int x, int y, int r, Color fg, Color halo, bool filled)
        {
            var rc = new Rectangle(x - r, y - r, r * 2, r * 2);
            using (var b = new SolidBrush(filled ? fg : A(halo, Math.Min((int)halo.A, 165)))) g.FillEllipse(b, rc);
            using (var p = new Pen(halo, Th.P(5))) g.DrawEllipse(p, rc);
            using (var p = new Pen(fg, Th.P(2) * 1.25f)) g.DrawEllipse(p, rc);
            if (!filled)
                using (var p = new Pen(fg, 1.4f))
                {
                    int c = Math.Max(2, r / 5);
                    g.DrawLine(p, x - r + 2, y, x - r + 2 + c, y); g.DrawLine(p, x + r - 2 - c, y, x + r - 2, y);
                    g.DrawLine(p, x, y - r + 2, x, y - r + 2 + c); g.DrawLine(p, x, y + r - 2 - c, x, y + r - 2);
                }
        }

        void DrawRec(Graphics g, Rectangle vs)
        {
            foreach (var sc in Screen.AllScreens)
                using (var p = new Pen(Th.Rec, Th.P(4))) g.DrawRectangle(p, sc.Bounds.X + Th.P(2), sc.Bounds.Y + Th.P(2), sc.Bounds.Width - Th.P(4), sc.Bounds.Height - Th.P(4));
            if (ShowMarks)
                for (int i = 0; i < Marks.Count; i++) DrawTarget(g, Marks[i], i, false, 1f);
            var pr = Screen.PrimaryScreen.Bounds;
            string msg = Paused ? "⏸ 일시정지 중  ·  다시 누르면 이어서 녹화" : "● 녹화 중  ·  평소처럼 클릭·드래그하세요";
            using (var f = new Font("Malgun Gothic", Th.P(13), FontStyle.Bold, GraphicsUnit.Pixel))
            {
                var sz = g.MeasureString(msg, f);
                var rr = new RectangleF(pr.X + (pr.Width - sz.Width) / 2 - Th.P(12), pr.Y + Th.P(10), sz.Width + Th.P(24), sz.Height + Th.P(10));
                using (var p = Th.Round(rr, rr.Height / 2)) using (var b = new SolidBrush(A(Th.Rec, 235))) g.FillPath(b, p);
                using (var b = new SolidBrush(Color.White)) g.DrawString(msg, f, b, rr.X + Th.P(12), rr.Y + Th.P(5));
            }
        }

        // 화면 좌표로 과녁 찾기 (위에 그린 것부터)
        public int Hit(Point p, out int part)
        {
            part = 0;
            var list = List != null ? List() : null;
            if (list == null) return -1;
            int r = R + Th.P(3);
            for (int i = list.Count - 1; i >= 0; i--)
            {
                var t = list[i];
                if (t.Kind == 1 && Dist(p, t.X2, t.Y2) <= r) { part = 1; return i; }
                if (Dist(p, t.X, t.Y) <= r) { part = 0; return i; }
            }
            return -1;
        }
        static double Dist(Point p, int x, int y) { double dx = p.X - x, dy = p.Y - y; return Math.Sqrt(dx * dx + dy * dy); }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (Mode != 0) return;
            var p = Cursor.Position;
            int part; int i = Hit(p, out part);
            if (i < 0) return;
            if (e.Button == MouseButtons.Right) { var h = MenuTarget; if (h != null) h(i, p); return; }
            if (e.Button != MouseButtons.Left) return;
            var t = List()[i];
            dragIdx = i; dragPart = part; dragStart = p; dragMoved = false;
            dragOrg = new Point(t.X, t.Y); dragOrg2 = new Point(t.X2, t.Y2);
            Capture = true;
        }
        protected override void OnMouseMove(MouseEventArgs e)
        {
            if (dragIdx < 0) { Cursor = Hit(Cursor.Position, out dragPart) >= 0 ? Cursors.SizeAll : Cursors.Default; dragPart = 0; return; }
            var p = Cursor.Position;
            int dx = p.X - dragStart.X, dy = p.Y - dragStart.Y;
            if (!dragMoved && Math.Abs(dx) + Math.Abs(dy) < 3) return;
            dragMoved = true;
            var list = List(); if (dragIdx >= list.Count) return;
            var t = list[dragIdx];
            var vs = SystemInformation.VirtualScreen;
            bool both = dragPart == 0 && t.Kind == 1 && (ModifierKeys & Keys.Shift) != 0;
            if (dragPart == 0)
            {
                t.X = Clamp(dragOrg.X + dx, vs.Left, vs.Right - 1); t.Y = Clamp(dragOrg.Y + dy, vs.Top, vs.Bottom - 1);
                if (both) { t.X2 = Clamp(dragOrg2.X + dx, vs.Left, vs.Right - 1); t.Y2 = Clamp(dragOrg2.Y + dy, vs.Top, vs.Bottom - 1); }
            }
            else { t.X2 = Clamp(dragOrg2.X + dx, vs.Left, vs.Right - 1); t.Y2 = Clamp(dragOrg2.Y + dy, vs.Top, vs.Bottom - 1); }
            Later();
        }
        protected override void OnMouseUp(MouseEventArgs e)
        {
            if (dragIdx < 0) return;
            bool moved = dragMoved; dragIdx = -1; Capture = false;
            if (moved) { Render(); var h = Moved; if (h != null) h(); }
        }
        protected override void OnMouseDoubleClick(MouseEventArgs e)
        {
            if (Mode != 0 || e.Button != MouseButtons.Left) return;
            int part; int i = Hit(Cursor.Position, out part);
            if (i >= 0) { var h = EditTarget; if (h != null) h(i); }
        }
        static int Clamp(int v, int a, int b) { return Math.Max(a, Math.Min(b, v)); }
    }

    // ===================== 도구 막대 =====================
    class BarForm : Form
    {
        public static readonly string[] All = { "play", "add", "swipe", "minus", "rec", "save", "list", "gear", "eye", "fold", "close" };
        public static readonly string[] Main = { "play", "add", "eye", "fold", "close" };
        public Settings S;
        public int Level;
        public Func<bool> Running;
        public Func<bool> TargetsHidden;
        public event Action<string> Tap;
        public event Action<string> Long;
        public event Action Moved;
        readonly ToolTip tip = new ToolTip { InitialDelay = 500, ShowAlways = true };
        int down = -1, hover = -1; Point downAt, orgLoc; bool dragging, longFired;
        readonly Timer longT = new Timer { Interval = 600 };
        string lastTip = "";

        public BarForm()
        {
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            StartPosition = FormStartPosition.Manual;
            TopMost = true;
            DoubleBuffered = true;
            longT.Tick += (s, e) =>
            {
                longT.Stop();
                if (down >= 0 && !dragging) { longFired = true; var h = Long; if (h != null) h(Items()[down]); down = -1; Invalidate(); }
            };
        }
        protected override CreateParams CreateParams
        {
            get { var cp = base.CreateParams; cp.ExStyle |= 0x80 | 0x08000000 | 0x8; return cp; }
        }
        protected override bool ShowWithoutActivation { get { return true; } }
        protected override void WndProc(ref Message m)
        {
            if (m.Msg == 0x21) { m.Result = (IntPtr)3; return; }
            base.WndProc(ref m);
        }

        public string[] Items() { return Level == 2 ? new[] { "play" } : Level == 1 ? Main : All; }
        bool Vertical { get { return S.BarLayout == 0; } }
        int B { get { return Th.P(Math.Max(28, Math.Min(72, S.BarSize))); } }
        int Pad { get { return Th.P(3); } }

        public static string TipOf(string k)
        {
            switch (k)
            {
                case "play": return "시작 / 정지 (길게 누르거나 오른쪽 클릭: 다시 펼치기)";
                case "add": return "과녁 추가 (오른쪽 클릭: 종류 고르기)";
                case "swipe": return "스와이프(드래그) 과녁 추가";
                case "minus": return "마지막 과녁 지우기";
                case "rec": return "녹화해서 과녁 만들기";
                case "save": return "지금 과녁 저장";
                case "list": return "저장한 과녁 불러오기";
                case "gear": return "설정 열기";
                case "eye": return "과녁 숨기기 / 보이기";
                case "fold": return "한 단계 접기 (전체 → 주요 → 시작만)";
                case "close": return "도구 막대 닫기";
            }
            return k;
        }

        // 크기를 바꿔도 화면 오른쪽·아래에 붙어 있던 쪽은 그대로
        public void Relayout()
        {
            var items = Items();
            int n = items.Length, b = B, p = Pad;
            var old = Bounds;
            var sz = Vertical ? new Size(b + p * 2, n * b + p * 2) : new Size(n * b + p * 2, b + p * 2);
            var wa = Screen.FromPoint(new Point(old.X + old.Width / 2, old.Y + old.Height / 2)).WorkingArea;
            int x = old.X, y = old.Y;
            if (old.Width > 0 && old.X + old.Width / 2 > wa.X + wa.Width / 2) x = old.Right - sz.Width;
            if (old.Height > 0 && old.Y + old.Height / 2 > wa.Y + wa.Height / 2) y = old.Bottom - sz.Height;
            Bounds = new Rectangle(x, y, sz.Width, sz.Height);
            Opacity = S.BarLook == 1 ? 0.78 : 1;
            Clamp();
            Invalidate();
        }

        public void Clamp()
        {
            var c = new Point(Left + Width / 2, Top + Height / 2);
            var wa = Screen.FromPoint(c).WorkingArea;
            int x = Math.Max(wa.Left, Math.Min(wa.Right - Width, Left));
            int y = Math.Max(wa.Top, Math.Min(wa.Bottom - Height, Top));
            if (x != Left || y != Top) Location = new Point(x, y);
        }

        int IndexAt(Point p)
        {
            int v = Vertical ? p.Y - Pad : p.X - Pad;
            int i = v / B;
            return i >= 0 && i < Items().Length ? i : -1;
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Th.Bg);
            if (S.BarLook == 0) using (var pen = new Pen(Th.Text, Math.Max(1f, Th.Scale * 1.5f))) g.DrawRectangle(pen, 0.75f, 0.75f, Width - 1.5f, Height - 1.5f);
            var items = Items();
            int b = B, p = Pad, isz = (int)(b * 0.62);
            for (int i = 0; i < items.Length; i++)
            {
                var r = Vertical ? new Rectangle(p, p + i * b, b, b) : new Rectangle(p + i * b, p, b, b);
                if (i == down || i == hover)
                    using (var br = new SolidBrush(Th.Mix(Th.Bg, Th.Text, i == down ? 0.22 : 0.1)))
                    using (var gp = Th.Round(new RectangleF(r.X + 1, r.Y + 1, r.Width - 2, r.Height - 2), Th.P(6))) g.FillPath(br, gp);
                string k = items[i];
                string ic = k;
                if (k == "play") ic = Running != null && Running() ? "stop" : "play";
                else if (k == "add") ic = "target";
                else if (k == "eye") ic = TargetsHidden != null && TargetsHidden() ? "eyeoff" : "eye";
                else if (k == "fold") ic = Vertical ? "down" : "left";
                var bmp = Ico.Get(ic, Th.Text, isz);
                g.DrawImage(bmp, r.X + (b - isz) / 2, r.Y + (b - isz) / 2);
            }
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            int i = IndexAt(e.Location);
            if (e.Button == MouseButtons.Right) { if (i >= 0) { var h = Long; if (h != null) h(Items()[i]); } return; }
            if (e.Button != MouseButtons.Left) return;
            down = i; downAt = Cursor.Position; orgLoc = Location; dragging = false; longFired = false;
            longT.Stop(); longT.Start();
            Capture = true;
            Invalidate();
        }
        protected override void OnMouseMove(MouseEventArgs e)
        {
            if (!Capture || (down < 0 && !dragging))
            {
                int h = IndexAt(e.Location);
                if (h != hover) { hover = h; Invalidate(); string t = h >= 0 ? TipOf(Items()[h]) : ""; if (t != lastTip) { lastTip = t; tip.SetToolTip(this, t); } }
                return;
            }
            var p = Cursor.Position;
            int dx = p.X - downAt.X, dy = p.Y - downAt.Y;
            if (!dragging && Math.Abs(dx) + Math.Abs(dy) > Th.P(5)) { dragging = true; longT.Stop(); }
            if (dragging) { Location = new Point(orgLoc.X + dx, orgLoc.Y + dy); Clamp(); }
        }
        protected override void OnMouseUp(MouseEventArgs e)
        {
            longT.Stop(); Capture = false;
            int i = down; bool dr = dragging; down = -1; dragging = false;
            Invalidate();
            if (dr) { var m = Moved; if (m != null) m(); return; }
            if (longFired || i < 0 || i != IndexAt(e.Location)) return;
            var h = Tap; if (h != null) h(Items()[i]);
        }
        protected override void OnMouseLeave(EventArgs e) { hover = -1; lastTip = ""; tip.Hide(this); Invalidate(); base.OnMouseLeave(e); }
    }

    // ===================== 녹화 중 작은 창 (완료 · 되돌리기 · 일시정지 · 표시 · 취소) =====================
    class RecPanel : Form
    {
        public event Action<string> Tap;
        public int Count;
        public bool Paused, Marks = true;
        readonly string[][] items = { new[] { "check", "완료" }, new[] { "undo", "되돌리기" }, new[] { "pause", "일시정지" }, new[] { "eye", "표시" }, new[] { "close", "취소" } };
        int down = -1, hover = -1; Point downAt, orgLoc; bool dragging;

        public RecPanel()
        {
            FormBorderStyle = FormBorderStyle.None; ShowInTaskbar = false; StartPosition = FormStartPosition.Manual; TopMost = true; DoubleBuffered = true;
            Font = Th.FB;
        }
        protected override CreateParams CreateParams { get { var cp = base.CreateParams; cp.ExStyle |= 0x80 | 0x08000000 | 0x8; return cp; } }
        protected override bool ShowWithoutActivation { get { return true; } }
        protected override void WndProc(ref Message m) { if (m.Msg == 0x21) { m.Result = (IntPtr)3; return; } base.WndProc(ref m); }

        int W0 { get { return Th.P(118); } }
        int W { get { return Th.P(74); } }
        int H { get { return Th.P(54); } }
        public void Place()
        {
            Size = new Size(W0 + W * (items.Length - 1) + Th.P(8), H + Th.P(8));
            var wa = Screen.PrimaryScreen.WorkingArea;
            Location = new Point(wa.X + (wa.Width - Width) / 2, wa.Y + Th.P(56));
        }
        Rectangle Cell(int i) { int x = Th.P(4) + (i == 0 ? 0 : W0 + (i - 1) * W); return new Rectangle(x, Th.P(4), i == 0 ? W0 : W, H); }
        int At(Point p) { for (int i = 0; i < items.Length; i++) if (Cell(i).Contains(p)) return i; return -1; }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias; g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(Th.Bg);
            using (var pen = new Pen(Th.Rec, Th.P(2))) g.DrawRectangle(pen, 1, 1, Width - 2, Height - 2);
            for (int i = 0; i < items.Length; i++)
            {
                var r = Cell(i);
                bool main = i == 0;
                Color bg = main ? Th.Text : (i == down ? Th.Mix(Th.Bg, Th.Text, 0.22) : i == hover ? Th.Mix(Th.Bg, Th.Text, 0.1) : Th.Bg);
                Color fg = main ? Th.Bg : Th.Text;
                using (var b = new SolidBrush(bg)) using (var gp = Th.Round(new RectangleF(r.X + 2, r.Y + 2, r.Width - 4, r.Height - 4), Th.P(8))) g.FillPath(b, gp);
                string ic = items[i][0], tx = items[i][1];
                if (ic == "pause" && Paused) { ic = "play"; tx = "이어서"; }
                if (ic == "eye" && !Marks) ic = "eyeoff";
                int isz = Th.P(main ? 26 : 22);
                if (main)
                {
                    g.DrawImage(Ico.Get(ic, fg, isz), r.X + Th.P(10), r.Y + (r.Height - isz) / 2);
                    TextRenderer.DrawText(g, "완료", Th.FB, new Rectangle(r.X + Th.P(40), r.Y + Th.P(8), r.Width - Th.P(42), Th.P(20)), fg, bg, TextFormatFlags.Left);
                    TextRenderer.DrawText(g, Count + "개 기록", Th.FS, new Rectangle(r.X + Th.P(40), r.Y + Th.P(27), r.Width - Th.P(42), Th.P(18)), fg, bg, TextFormatFlags.Left);
                }
                else
                {
                    g.DrawImage(Ico.Get(ic, fg, isz), r.X + (r.Width - isz) / 2, r.Y + Th.P(6));
                    TextRenderer.DrawText(g, tx, Th.FS, new Rectangle(r.X, r.Y + Th.P(31), r.Width, Th.P(18)), fg, bg, TextFormatFlags.HorizontalCenter);
                }
            }
        }
        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (e.Button != MouseButtons.Left) return;
            down = At(e.Location); downAt = Cursor.Position; orgLoc = Location; dragging = false; Capture = true; Invalidate();
        }
        protected override void OnMouseMove(MouseEventArgs e)
        {
            if (!Capture) { int h = At(e.Location); if (h != hover) { hover = h; Invalidate(); } return; }
            var p = Cursor.Position; int dx = p.X - downAt.X, dy = p.Y - downAt.Y;
            if (!dragging && Math.Abs(dx) + Math.Abs(dy) > Th.P(5)) dragging = true;
            if (dragging)
            {
                var wa = Screen.FromPoint(p).WorkingArea;
                Location = new Point(Math.Max(wa.Left, Math.Min(wa.Right - Width, orgLoc.X + dx)), Math.Max(wa.Top, Math.Min(wa.Bottom - Height, orgLoc.Y + dy)));
            }
        }
        protected override void OnMouseUp(MouseEventArgs e)
        {
            Capture = false; int i = down; bool dr = dragging; down = -1; dragging = false; Invalidate();
            if (dr || i < 0 || i != At(e.Location)) return;
            var h = Tap; if (h != null) h(items[i][0]);
        }
        protected override void OnMouseLeave(EventArgs e) { hover = -1; Invalidate(); base.OnMouseLeave(e); }
    }

    // ===================== 과녁 실행 중 상태 카드 (정지 | 일시정지 | 반복·진행 / 시간) =====================
    class RunCard : Form
    {
        public Func<TargetRunner> Runner;
        public Settings S;
        public event Action Stop, Pause;
        int down = -1, hover = -1; Point downAt, orgLoc; bool dragging;
        static readonly Font SmallB = new Font("Malgun Gothic", 8f, FontStyle.Bold);

        public RunCard()
        {
            FormBorderStyle = FormBorderStyle.None; ShowInTaskbar = false; StartPosition = FormStartPosition.Manual; TopMost = true; DoubleBuffered = true;
            Size = new Size(Th.P(178), Th.P(42));
        }
        protected override CreateParams CreateParams { get { var cp = base.CreateParams; cp.ExStyle |= 0x80 | 0x08000000 | 0x8; return cp; } }
        protected override bool ShowWithoutActivation { get { return true; } }
        protected override void WndProc(ref Message m) { if (m.Msg == 0x21) { m.Result = (IntPtr)3; return; } base.WndProc(ref m); }

        Rectangle StopR { get { return new Rectangle(Th.P(3), Th.P(3), Th.P(32), Height - Th.P(6)); } }
        Rectangle PauseR { get { return new Rectangle(Th.P(38), Th.P(3), Th.P(32), Height - Th.P(6)); } }
        int At(Point p) { return StopR.Contains(p) ? 0 : PauseR.Contains(p) ? 1 : -1; }

        public void PlaceAt(Rectangle near)
        {
            var wa = Screen.FromPoint(new Point(near.X + near.Width / 2, near.Y + near.Height / 2)).WorkingArea;
            int x = near.Right - Width, y = near.Top;
            if (near.X + near.Width / 2 < wa.X + wa.Width / 2) x = near.Left;
            Location = new Point(Math.Max(wa.Left, Math.Min(wa.Right - Width, x)), Math.Max(wa.Top, Math.Min(wa.Bottom - Height, y)));
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias; g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.Clear(Th.Bg);
            using (var pen = new Pen(Th.Text, Math.Max(1f, Th.Scale * 1.5f))) g.DrawRectangle(pen, 0.75f, 0.75f, Width - 1.5f, Height - 1.5f);
            var r = Runner != null ? Runner() : null;
            bool paused = r != null && r.Paused;
            for (int i = 0; i < 2; i++)
            {
                var rc = i == 0 ? StopR : PauseR;
                if (i == down || i == hover)
                    using (var b = new SolidBrush(Th.Mix(Th.Bg, Th.Text, i == down ? 0.22 : 0.1))) using (var gp = Th.Round(rc, Th.P(5))) g.FillPath(b, gp);
                int isz = Th.P(18);
                g.DrawImage(Ico.Get(i == 0 ? "stop" : (paused ? "play" : "pause"), Th.Text, isz), rc.X + (rc.Width - isz) / 2, rc.Y + (rc.Height - isz) / 2);
            }
            using (var p = new Pen(Th.Line, 1))
            {
                g.DrawLine(p, Th.P(36), Th.P(10), Th.P(36), Height - Th.P(10));
                g.DrawLine(p, Th.P(73), Th.P(10), Th.P(73), Height - Th.P(10));
            }
            int x0 = Th.P(80);
            string loop = r == null ? "0" : (r.Loops + 1) + (S.TStopMode == 1 ? "/" + S.TRepeat : "");
            string step = r == null ? "0 / 0" : Math.Max(0, r.Cur + 1) + " / " + r.Total;
            int isz2 = Th.P(11), ty = Th.P(4);
            g.DrawImage(Ico.Get("repeat", Th.Text, isz2), x0, ty + Th.P(2));
            var f = SmallB;
            var lsz = TextRenderer.MeasureText(loop, f, Size.Empty, TextFormatFlags.NoPadding);
            TextRenderer.DrawText(g, loop, f, new Point(x0 + isz2 + Th.P(2), ty), Th.Text, TextFormatFlags.NoPadding);
            int x1 = x0 + isz2 + Th.P(2) + lsz.Width + Th.P(5);
            using (var p = new Pen(Th.Line, 1)) g.DrawLine(p, x1, ty + Th.P(2), x1, ty + Th.P(13));
            g.DrawImage(Ico.Get("route", Th.Text, isz2), x1 + Th.P(5), ty + Th.P(2));
            TextRenderer.DrawText(g, step, f, new Point(x1 + Th.P(5) + isz2 + Th.P(2), ty), Th.Text, TextFormatFlags.NoPadding);
            var el = r == null ? TimeSpan.Zero : r.Elapsed;
            string tm = ((int)el.TotalHours).ToString("00") + ":" + el.Minutes.ToString("00") + ":" + el.Seconds.ToString("00");
            using (var big = new Font("Consolas", Th.P(15), FontStyle.Bold, GraphicsUnit.Pixel))
                TextRenderer.DrawText(g, tm, big, new Point(x0 - Th.P(1), Th.P(19)), paused ? Th.Sub : Th.Text, TextFormatFlags.NoPadding);
        }
        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (e.Button != MouseButtons.Left) return;
            // 정지·일시정지는 누르는 순간 바로 (실행 중 커서가 움직여도 카드가 끌려가지 않게)
            int i = At(e.Location);
            if (i >= 0) { var h = i == 0 ? Stop : Pause; if (h != null) h(); down = -1; Invalidate(); return; }
            down = -1; downAt = Cursor.Position; orgLoc = Location; dragging = false; Capture = true;
        }
        protected override void OnMouseMove(MouseEventArgs e)
        {
            if (!Capture) { int h = At(e.Location); if (h != hover) { hover = h; Invalidate(); } return; }
            var p = Cursor.Position; int dx = p.X - downAt.X, dy = p.Y - downAt.Y;
            if (!dragging && Math.Abs(dx) + Math.Abs(dy) > Th.P(5)) dragging = true;
            if (dragging)
            {
                var wa = Screen.FromPoint(p).WorkingArea;
                Location = new Point(Math.Max(wa.Left, Math.Min(wa.Right - Width, orgLoc.X + dx)), Math.Max(wa.Top, Math.Min(wa.Bottom - Height, orgLoc.Y + dy)));
            }
        }
        protected override void OnMouseUp(MouseEventArgs e) { Capture = false; dragging = false; Invalidate(); }
        protected override void OnMouseLeave(EventArgs e) { hover = -1; Invalidate(); base.OnMouseLeave(e); }
    }

    // ===================== 막대 · 과녁 · 녹화를 묶는 곳 =====================
    class Floating
    {
        public static Floating I;
        readonly MainForm main; readonly Store st; readonly Engine eng;
        Settings S { get { return st.Settings; } }
        public readonly BarForm Bar;
        public readonly TargetOverlay Ov;
        RecPanel rp;
        RunCard card;
        bool barBeforeRun;
        public bool Hidden;
        public bool Recording;
        bool recPaused;
        readonly List<Tgts.Press> presses = new List<Tgts.Press>();
        Tgts.Press curPress;
        readonly Timer tick = new Timer { Interval = 100 };
        int shownCur = -2;
        public event Action Changed;

        public Floating(MainForm m, Store s, Engine e)
        {
            I = this; main = m; st = s; eng = e;
            Ov = new TargetOverlay { S = S, List = () => st.Cur };
            Ov.EditTarget += i => EditTarget(i);
            Ov.MenuTarget += (i, p) => TargetMenu(i, p);
            Ov.Moved += () => Save();
            Bar = new BarForm { S = S, Running = () => eng.Targets.On, TargetsHidden = () => Hidden };
            Bar.Level = Math.Max(0, Math.Min(2, S.BarLevel));
            Bar.Tap += OnTap;
            Bar.Long += OnLong;
            Bar.Moved += () => { S.BarX = Bar.Left; S.BarY = Bar.Top; Save(); };
            eng.Targets.RunChanged += on => main.Later(() => OnRun(on));
            tick.Tick += (s2, e2) =>
            {
                // 이 프로그램의 창(설정창 포함)을 쓰는 동안은 과녁을 흐리게
                var af = Form.ActiveForm;
                bool dim = af != null && !(af is BarForm) && !(af is RecPanel) && !(af is TargetOverlay) && !(af is CaptureForm);
                if (dim != Ov.Dim) { Ov.Dim = dim; if (Ov.Visible && !Recording) Ov.Render(); }
                if (eng.Targets.On && !Hidden && eng.Targets.Cur != shownCur) { shownCur = eng.Targets.Cur; Ov.Cur = shownCur; Ov.Render(); }
                if (card != null && card.Visible) card.Invalidate();
            };
            tick.Start();
        }

        void Save() { main.MarkDirty(); var h = Changed; if (h != null) h(); }

        public bool Shown { get { return Bar.Visible; } }

        public void ShowBar()
        {
            S.BarOn = true;
            var wa = Screen.PrimaryScreen.WorkingArea;
            if (S.BarX == -1 && S.BarY == -1) { S.BarX = wa.Right - Th.P(S.BarSize) - Th.P(30); S.BarY = wa.Top + wa.Height / 4; }
            Bar.Bounds = new Rectangle(S.BarX, S.BarY, 1, 1);
            Bar.Location = new Point(S.BarX, S.BarY);
            Bar.Level = Math.Max(0, Math.Min(2, S.BarLevel));
            if (!Bar.Visible) Bar.Show();
            Bar.Relayout();
            // 화면 구성이 바뀌어 위치가 화면 밖이면 안으로
            bool inside = false;
            foreach (var sc in Screen.AllScreens) if (sc.WorkingArea.IntersectsWith(Bar.Bounds)) inside = true;
            if (!inside) { Bar.Location = new Point(wa.Right - Bar.Width - Th.P(30), wa.Top + wa.Height / 4); Bar.Clamp(); }
            Hidden = false;
            Ov.Mode = 0; Ov.SetPass(false); Ov.Render();
            Bar.BringToFront();
            Save();
        }

        public void CloseBar()
        {
            eng.Targets.Stop();
            if (Recording) CancelRec();
            Bar.Hide(); Ov.Hide();
            S.BarOn = false;
            Save();
        }

        public void Restyle() { if (Bar.Visible) { Bar.Relayout(); Ov.Render(); } }
        public void Reload() { if (Bar.Visible && !Hidden && !Recording) Ov.Render(); else if (!Bar.Visible) Ov.Hide(); }

        // 화면 찍기 등을 할 때 잠깐 숨기기
        bool tmpBar, tmpOv;
        public void HideTemp() { tmpBar = Bar.Visible; tmpOv = Ov.Visible; Bar.Hide(); Ov.Hide(); }
        public void RestoreTemp() { if (tmpBar) Bar.Show(); if (tmpOv) Ov.Render(); tmpBar = tmpOv = false; }

        public void ToggleRun()
        {
            if (Recording) return;
            if (eng.Targets.On) { eng.Targets.Stop(); return; }
            if (st.Cur.Count == 0) { eng.Note("과녁이 없어요. 도구 막대의 ◉로 과녁을 놓으세요."); if (!Bar.Visible) ShowBar(); return; }
            eng.Targets.Start(st.Cur);
        }

        void OnRun(bool on)
        {
            Ov.Mode = on ? 1 : 0; Ov.Cur = -1; shownCur = -2;
            Ov.SetPass(on);
            // 실행 중에는 막대 대신 상태 카드 (정지 · 일시정지 · 반복 · 진행 · 시간)
            if (card == null)
            {
                card = new RunCard { S = S, Runner = () => eng.Targets };
                card.Stop += () => eng.Targets.Stop();
                card.Pause += () => { eng.Targets.TogglePause(); card.Invalidate(); };
            }
            if (on)
            {
                barBeforeRun = Bar.Visible;
                card.PlaceAt(Bar.Visible ? Bar.Bounds : new Rectangle(Screen.PrimaryScreen.WorkingArea.Right - Th.P(320), Screen.PrimaryScreen.WorkingArea.Top + Th.P(80), 1, 1));
                if (Bar.Visible) Bar.Hide();
                card.Show();
            }
            else
            {
                card.Hide();
                if (barBeforeRun && S.BarOn && !Recording) { Bar.Show(); Bar.Clamp(); }
            }
            if (Bar.Visible && !Hidden) Ov.Render();
            Bar.Invalidate();
            var h = Changed; if (h != null) h();
        }

        void OnTap(string k)
        {
            switch (k)
            {
                case "play": ToggleRun(); break;
                case "add": Add(0, 0, 0); break;
                case "swipe": Add(1, 0, 0); break;
                case "minus":
                    if (st.Cur.Count == 0) { eng.Note("지울 과녁이 없어요"); break; }
                    st.Cur.RemoveAt(st.Cur.Count - 1); Ov.Render(); Save(); break;
                case "rec": StartRec(); break;
                case "save": SaveSet(); break;
                case "list": SetsMenu(); break;
                case "gear": main.OpenPage("막대"); break;
                case "eye": SetHidden(!Hidden); break;
                case "fold":
                    Bar.Level = Math.Min(2, Bar.Level + 1); Bar.Relayout();
                    if (Bar.Level == 2) eng.Note("시작 버튼만 남겼어요. ▶를 길게 누르거나 오른쪽 클릭하면 다시 펼쳐져요.");
                    break;
                case "close": CloseBar(); eng.Note("도구 막대를 닫았어요. 프로그램의 「막대」 탭이나 트레이에서 다시 열 수 있어요."); break;
            }
            Bar.Invalidate();
        }

        void OnLong(string k)
        {
            if (k == "play") { Bar.Level = 0; Bar.Relayout(); return; }
            if (k == "add") { AddMenu(); return; }
            if (k == "fold") { Bar.Level = 2; Bar.Relayout(); return; }
            OnTap(k);
        }

        public void SetHidden(bool h)
        {
            Hidden = h;
            if (h) Ov.Hide(); else Ov.Render();
            Bar.Invalidate();
        }

        void AddMenu()
        {
            var m = main.PopMenu();
            m.Items.Add("클릭", null, (s, e) => Add(0, 0, 0));
            m.Items.Add("더블클릭", null, (s, e) => Add(0, 1, 0));
            m.Items.Add("길게 누르기", null, (s, e) => Add(0, 2, 0));
            m.Items.Add("오른쪽 클릭", null, (s, e) => Add(0, 0, 1));
            m.Items.Add("스와이프 (드래그)", null, (s, e) => Add(1, 0, 0));
            m.Items.Add(new ToolStripSeparator());
            m.Items.Add("취소", null, (s, e) => { });
            m.Show(Cursor.Position);
        }

        public void Add(int kind, int mode, int btn)
        {
            if (Recording) return;
            var wa = Screen.FromControl(Bar.Visible ? (Control)Bar : main).WorkingArea;
            int n = st.Cur.Count;
            int off = (n % 6) * Th.P(36);
            var t = new Tgt { Kind = kind, Mode = mode, Btn = btn, X = wa.X + wa.Width / 2 - Th.P(90) + off, Y = wa.Y + wa.Height / 2 - Th.P(60) + off };
            if (kind == 1) { t.X2 = t.X + Th.P(180); t.Y2 = t.Y; }
            if (mode == 2) t.Hold = 600;
            st.Cur.Add(t);
            if (Hidden) SetHidden(false);
            if (!Bar.Visible) ShowBar(); else Ov.Render();
            Save();
            if (n == 0) eng.Note("과녁을 끌어서 누를 곳에 놓으세요. 두 번 클릭하면 설정, 오른쪽 클릭하면 메뉴.");
        }

        // F8: 마우스가 있는 자리에 클릭 과녁 바로 놓기. 몇 번째인지 반환
        public int AddAt(Point p)
        {
            if (Recording) return st.Cur.Count;
            st.Cur.Add(new Tgt { X = p.X, Y = p.Y });
            if (Hidden) SetHidden(false);
            if (!Bar.Visible) ShowBar(); else Ov.Render();
            Save();
            return st.Cur.Count;
        }

        void TargetMenu(int i, Point p)
        {
            if (i < 0 || i >= st.Cur.Count) return;
            var t = st.Cur[i];
            var m = main.PopMenu();
            m.Items.Add((i + 1) + "번 과녁 설정…", null, (s, e) => EditTarget(i));
            m.Items.Add("복제", null, (s, e) => { var c = t.Clone(); c.X += Th.P(30); c.Y += Th.P(30); if (c.Kind == 1) { c.X2 += Th.P(30); c.Y2 += Th.P(30); } st.Cur.Insert(i + 1, c); Ov.Render(); Save(); });
            m.Items.Add(t.Off ? "건너뛰기 끄기" : "건너뛰기 켜기", null, (s, e) => { t.Off = !t.Off; Ov.Render(); Save(); });
            if (i > 0) m.Items.Add("순서 앞으로", null, (s, e) => { st.Cur.RemoveAt(i); st.Cur.Insert(i - 1, t); Ov.Render(); Save(); });
            if (i < st.Cur.Count - 1) m.Items.Add("순서 뒤로", null, (s, e) => { st.Cur.RemoveAt(i); st.Cur.Insert(i + 1, t); Ov.Render(); Save(); });
            m.Items.Add("삭제", null, (s, e) => { st.Cur.Remove(t); Ov.Render(); Save(); });
            m.Items.Add(new ToolStripSeparator());
            m.Items.Add("취소", null, (s, e) => { });
            m.Show(p);
        }

        public void EditTarget(int i)
        {
            if (i < 0 || i >= st.Cur.Count) return;
            using (var d = new TgtDialog(st.Cur[i], i, S))
            {
                var r = d.ShowDialog();
                if (r == DialogResult.OK) st.Cur[i] = d.Result;
                else if (r == DialogResult.Abort) st.Cur.RemoveAt(i);
                else return;
            }
            Ov.Render(); Save();
        }

        // ---------- 저장 · 불러오기 ----------
        public void SaveSet()
        {
            if (st.Cur.Count == 0) { eng.Note("저장할 과녁이 없어요"); return; }
            string def = st.CurName.Length > 0 ? st.CurName : "과녁 " + (st.Sets.Count + 1);
            string name = Ask.Text("과녁 저장", "이름을 정하세요. 같은 이름이 있으면 덮어써요.", def);
            if (name == null) return;
            name = name.Trim(); if (name.Length == 0) return;
            var set = st.Sets.Find(x => x.Name == name);
            if (set == null) { set = new TSet { Name = name }; st.Sets.Add(set); }
            set.Tgts = Tgts.Copy(st.Cur);
            set.Saved = DateTime.Now.ToString("yyyy-MM-dd HH:mm");
            st.CurName = name;
            Save();
            eng.Note("「" + name + "」 저장했어요 (과녁 " + set.Tgts.Count + "개)");
        }

        public void Load(TSet set)
        {
            eng.Targets.Stop();
            st.Cur = Tgts.Copy(set.Tgts);
            st.CurName = set.Name;
            if (!Bar.Visible) ShowBar(); else { SetHidden(false); Ov.Render(); }
            Save();
            eng.Note("「" + set.Name + "」 불러왔어요 (과녁 " + st.Cur.Count + "개)");
        }

        void SetsMenu()
        {
            var m = main.PopMenu();
            if (st.Sets.Count == 0) m.Items.Add("저장한 과녁이 없어요").Enabled = false;
            foreach (var s in st.Sets)
            {
                var set = s;
                m.Items.Add((set.Name == st.CurName ? "✔ " : "    ") + set.Name + "  (" + set.Tgts.Count + "개)", null, (a, b) => Load(set));
            }
            m.Items.Add(new ToolStripSeparator());
            m.Items.Add("저장 목록 관리…", null, (a, b) => main.OpenPage("막대"));
            m.Items.Add("취소", null, (a, b) => { });
            m.Show(Cursor.Position);
        }

        // ---------- 녹화 ----------
        public void StartRec()
        {
            if (Recording) return;
            eng.Targets.Stop();
            Recording = true; recPaused = false;
            presses.Clear(); curPress = null;
            Bar.Hide();
            Ov.Mode = 2; Ov.Marks = new List<Tgt>(); Ov.Paused = false; Ov.ShowMarks = true;
            Ov.SetPass(true); Ov.Render();
            if (rp == null) { rp = new RecPanel(); rp.Tap += RecTap; }
            rp.Count = 0; rp.Paused = false; rp.Marks = true;
            rp.Place(); rp.Show(); rp.Invalidate();
            eng.Note("녹화 시작! 평소처럼 클릭·드래그하세요. 끝나면 「완료」");
            var h = Changed; if (h != null) h();
        }

        void RecTap(string k)
        {
            switch (k)
            {
                case "check": FinishRec(); break;
                case "undo":
                    if (presses.Count == 0) { eng.Note("지울 동작이 없어요"); break; }
                    presses.RemoveAt(presses.Count - 1); RecUpdate(); break;
                case "pause": recPaused = !recPaused; curPress = null; rp.Paused = Ov.Paused = recPaused; rp.Invalidate(); Ov.Render(); break;
                case "eye": rp.Marks = Ov.ShowMarks = !Ov.ShowMarks; rp.Invalidate(); Ov.Render(); break;
                case "close": CancelRec(); break;
            }
        }

        void RecUpdate()
        {
            Ov.Marks = Tgts.FromPresses(presses);
            rp.Count = Ov.Marks.Count; rp.Invalidate();
            Ov.Render();
        }

        // 마우스 감시에서 불림 (UI 스레드)
        public void RecMouse(int msg, int x, int y, int time)
        {
            if (!Recording || recPaused) return;
            int btn = -1; bool isDown = false, isUp = false;
            switch (msg)
            {
                case 0x201: btn = 0; isDown = true; break;
                case 0x202: btn = 0; isUp = true; break;
                case 0x204: btn = 1; isDown = true; break;
                case 0x205: btn = 1; isUp = true; break;
                case 0x207: btn = 2; isDown = true; break;
                case 0x208: btn = 2; isUp = true; break;
                default: return;
            }
            if (isDown)
            {
                if (rp != null && rp.Visible && rp.Bounds.Contains(x, y)) { curPress = null; return; }
                curPress = new Tgts.Press { Btn = btn, X = x, Y = y, X2 = x, Y2 = y, Down = time, Up = time };
            }
            else if (isUp && curPress != null && curPress.Btn == btn)
            {
                curPress.X2 = x; curPress.Y2 = y; curPress.Up = time;
                presses.Add(curPress); curPress = null;
                RecUpdate();
            }
        }

        void EndRecUi()
        {
            Recording = false;
            if (rp != null) rp.Hide();
            Ov.Mode = 0; Ov.Marks = new List<Tgt>(); Ov.SetPass(false);
            if (!Bar.Visible) Bar.Show();
            Bar.Relayout();
            Hidden = false; Ov.Render();
            var h = Changed; if (h != null) h();
        }

        public void FinishRec()
        {
            var list = Tgts.FromPresses(presses);
            presses.Clear();
            if (!S.TRecWait) foreach (var t in list) t.Wait = 0;
            if (list.Count == 0) { EndRecUi(); eng.Note("기록된 동작이 없어서 그대로 뒀어요"); return; }
            // 녹화 전 과녁은 「녹화 전 과녁」으로 따로 남겨 둠
            if (st.Cur.Count > 0)
            {
                var bak = st.Sets.Find(x => x.Name == "녹화 전 과녁");
                if (bak == null) { bak = new TSet { Name = "녹화 전 과녁" }; st.Sets.Add(bak); }
                bak.Tgts = Tgts.Copy(st.Cur); bak.Saved = DateTime.Now.ToString("yyyy-MM-dd HH:mm");
            }
            st.Cur = list; st.CurName = "";
            EndRecUi();
            Save();
            eng.Note("녹화 끝: 과녁 " + list.Count + "개로 바꿨어요 (예전 과녁은 「녹화 전 과녁」에 저장)");
        }

        public void CancelRec()
        {
            presses.Clear(); curPress = null;
            EndRecUi();
            eng.Note("녹화를 취소했어요");
        }
    }

    // ===================== 과녁 하나 설정창 =====================
    class TgtDialog : Form
    {
        public Tgt Result;
        public TgtDialog(Tgt src, int idx, Settings s)
        {
            var t = src.Clone();
            Text = (idx + 1) + "번 과녁";
            FormBorderStyle = FormBorderStyle.FixedDialog; MaximizeBox = MinimizeBox = false; ShowInTaskbar = false;
            StartPosition = FormStartPosition.CenterScreen; TopMost = true;
            BackColor = Th.Panel; ForeColor = Th.Text; Font = Th.F;
            var tbl = new TableLayoutPanel { ColumnCount = 2, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, BackColor = Color.Transparent, Location = new Point(Th.P(14), Th.P(10)) };
            tbl.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, Th.P(120)));
            tbl.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            Action<string, Control[]> row = (label, cs) =>
            {
                var l = Th.L(label, Th.F, Th.Sub); l.Margin = new Padding(0, Th.P(9), Th.P(4), 0);
                var f = new Flow().Add(cs);
                tbl.RowCount++;
                tbl.Controls.Add(l, 0, tbl.RowCount - 1); tbl.Controls.Add(f, 1, tbl.RowCount - 1);
            };
            var kind = Th.Combo(new[] { "클릭", "스와이프 (드래그)" }, t.Kind, 170);
            var btn = Th.Combo(new[] { "왼쪽", "오른쪽", "가운데" }, t.Btn, 100);
            var mode = Th.Combo(new[] { "한 번", "더블클릭", "길게 누르기" }, t.Mode, 120);
            var hold = new NumBox(t.Hold > 0 ? t.Hold : 600, 50, 60000, 50, 120);
            var cnt = new NumBox(Math.Max(1, t.Count), 1, 10000, 1, 120);
            var ms = new NumBox(t.Ms, 30, 20000, 50, 120);
            var wait = new NumBox(t.Wait, 0, 3600000, 50, 130);
            var x = new NumBox(t.X, -99999, 99999, 1, 110); var y = new NumBox(t.Y, -99999, 99999, 1, 110);
            var x2 = new NumBox(t.X2, -99999, 99999, 1, 110); var y2 = new NumBox(t.Y2, -99999, 99999, 1, 110);
            var off = new Switch(t.Off);
            row("종류", new Control[] { kind });
            row("버튼", new Control[] { btn });
            var modeL = Th.L("ms", Th.FS, Th.Sub);
            row("누르는 방식", new Control[] { mode, hold, modeL });
            row("누를 횟수", new Control[] { cnt, Th.L("번", Th.FS, Th.Sub) });
            row("스와이프 시간", new Control[] { ms, Th.L("ms", Th.FS, Th.Sub) });
            row("다음까지 대기", new Control[] { wait, Th.L("ms  (0 = 기본 간격 " + s.TInterval + "ms)", Th.FS, Th.Sub) });
            row("위치", new Control[] { Th.L("X", Th.FB), x, Th.L("Y", Th.FB), y });
            row("끝 위치", new Control[] { Th.L("X", Th.FB), x2, Th.L("Y", Th.FB), y2 });
            row("건너뛰기", new Control[] { off });
            Action vis = () =>
            {
                bool sw = kind.SelectedIndex == 1;
                mode.Enabled = !sw; hold.Visible = modeL.Visible = !sw && mode.SelectedIndex == 2;
                ms.Enabled = sw; x2.Enabled = y2.Enabled = sw;
            };
            kind.SelectedIndexChanged += (a, b) => vis(); mode.SelectedIndexChanged += (a, b) => vis();
            vis();
            var bar = new Flow();
            var del = new Btn("삭제", Th.Panel2);
            var no = new Btn("취소", Th.Panel2, 90);
            var ok = new Btn("확인", Th.Accent, 90);
            bar.Add(ok, no, del);
            ok.Click += (a, b) =>
            {
                t.Kind = kind.SelectedIndex; t.Btn = btn.SelectedIndex; t.Mode = mode.SelectedIndex; t.Hold = hold.Value; t.Count = cnt.Value;
                t.Ms = ms.Value; t.Wait = wait.Value; t.X = x.Value; t.Y = y.Value; t.Off = off.On;
                if (t.Kind == 1)
                {
                    t.X2 = x2.Value; t.Y2 = y2.Value;
                    if (t.X2 == t.X && t.Y2 == t.Y) t.X2 = t.X + Th.P(150);
                }
                Result = t; DialogResult = DialogResult.OK; Close();
            };
            no.Click += (a, b) => { DialogResult = DialogResult.Cancel; Close(); };
            del.Click += (a, b) => { DialogResult = DialogResult.Abort; Close(); };
            CancelButton = no; AcceptButton = ok;
            Controls.Add(tbl); Controls.Add(bar);
            var ps = tbl.GetPreferredSize(Size.Empty);
            tbl.Size = ps;
            var bs = bar.GetPreferredSize(Size.Empty);
            bar.Location = new Point(Th.P(14) + Th.P(118), tbl.Bottom + Th.P(10));
            ClientSize = new Size(Math.Max(ps.Width, Th.P(118) + bs.Width) + Th.P(28), bar.Bottom + bs.Height + Th.P(14));
        }
        protected override void OnHandleCreated(EventArgs e) { base.OnHandleCreated(e); if (Th.Dark) Native.DarkTitleBar(Handle); }
    }

    // ===================== 짧은 글 묻기 · 확인 (항상 취소 있음) =====================
    static class Ask
    {
        public static string Text(string title, string msg, string def)
        {
            using (var f = new Form())
            {
                f.Text = title; f.FormBorderStyle = FormBorderStyle.FixedDialog; f.MaximizeBox = f.MinimizeBox = false; f.ShowInTaskbar = false;
                f.StartPosition = FormStartPosition.CenterScreen; f.TopMost = true; f.BackColor = Th.Panel; f.ForeColor = Th.Text; f.Font = Th.F;
                f.ClientSize = new Size(Th.P(380), Th.P(140));
                var l = Th.L(msg, Th.F, Th.Sub); l.Location = new Point(Th.P(14), Th.P(12)); l.MaximumSize = new Size(Th.P(350), 0);
                var tb = Th.Box(def, 350); tb.Location = new Point(Th.P(14), Th.P(48));
                var ok = new Btn("확인", Th.Accent, 90) { Location = new Point(Th.P(180), Th.P(94)) };
                var no = new Btn("취소", Th.Panel2, 90) { Location = new Point(Th.P(276), Th.P(94)) };
                ok.Click += (a, b) => { f.DialogResult = DialogResult.OK; f.Close(); };
                no.Click += (a, b) => { f.DialogResult = DialogResult.Cancel; f.Close(); };
                f.AcceptButton = ok; f.CancelButton = no;
                f.Controls.AddRange(new Control[] { l, tb, ok, no });
                f.HandleCreated += (a, b) => { if (Th.Dark) Native.DarkTitleBar(f.Handle); };
                f.Shown += (a, b) => { f.Activate(); tb.Focus(); tb.SelectAll(); };
                return f.ShowDialog() == DialogResult.OK ? tb.Text : null;
            }
        }

        public static bool Yes(string title, string msg, string yes = "확인")
        {
            using (var f = new Form())
            {
                f.Text = title; f.FormBorderStyle = FormBorderStyle.FixedDialog; f.MaximizeBox = f.MinimizeBox = false; f.ShowInTaskbar = false;
                f.StartPosition = FormStartPosition.CenterScreen; f.TopMost = true; f.BackColor = Th.Panel; f.ForeColor = Th.Text; f.Font = Th.F;
                var l = Th.L(msg, Th.F, Th.Text); l.Location = new Point(Th.P(14), Th.P(14)); l.MaximumSize = new Size(Th.P(380), 0);
                f.Controls.Add(l);
                int h = l.PreferredHeight + Th.P(20);
                f.ClientSize = new Size(Th.P(410), h + Th.P(60));
                int ow = Math.Max(Th.P(110), TextRenderer.MeasureText(yes, Th.FB).Width + Th.P(36));
                var no = new Btn("취소", Th.Panel2, 90) { Location = new Point(Th.P(306), h + Th.P(10)) };
                var ok = new Btn(yes, Th.Accent) { Width = ow, Height = no.Height, Location = new Point(no.Left - Th.P(8) - ow, h + Th.P(10)) };
                ok.Click += (a, b) => { f.DialogResult = DialogResult.OK; f.Close(); };
                no.Click += (a, b) => { f.DialogResult = DialogResult.Cancel; f.Close(); };
                f.AcceptButton = ok; f.CancelButton = no;
                f.Controls.Add(ok); f.Controls.Add(no);
                f.HandleCreated += (a, b) => { if (Th.Dark) Native.DarkTitleBar(f.Handle); };
                return f.ShowDialog() == DialogResult.OK;
            }
        }
    }
}
