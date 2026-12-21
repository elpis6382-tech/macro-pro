using System;
using System.Diagnostics;
using System.Drawing.Drawing2D;
using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace KeyMacroPro
{
    // 전역 키보드·마우스 감시
    class Hooks : IDisposable
    {
        IntPtr kh, mh;
        readonly Native.HookProc kp, mp;
        public Action<int, bool, int> Key;              // vk, 눌림, 시간
        public Action<int, int, int, int, int> Mouse;
        public Action<int, int, int, int> MouseInjected;   // 원격 조종 프로그램 등으로 들어온 입력    // msg, x, y, data, 시간

        public Hooks()
        {
            kp = KeyProc; mp = MouseProc;
        }

        // 감시는 따로 둔 스레드에서: 화면(UI)이 잠깐 바빠도 마우스·키보드가 느려지지 않게
        System.Threading.Thread th;
        public bool Install()
        {
            if (!Native.IsWindows) return false;
            bool ok = false;
            var ready = new System.Threading.ManualResetEvent(false);
            th = new System.Threading.Thread(() =>
            {
                try
                {
                    IntPtr mod = Native.GetModuleHandle(Process.GetCurrentProcess().MainModule.ModuleName);
                    kh = Native.SetWindowsHookEx(Native.WH_KEYBOARD_LL, kp, mod, 0);
                    mh = Native.SetWindowsHookEx(Native.WH_MOUSE_LL, mp, mod, 0);
                    ok = kh != IntPtr.Zero;
                }
                catch { ok = false; }
                ready.Set();
                if (ok) Application.Run();
            }) { IsBackground = true, Priority = System.Threading.ThreadPriority.Highest, Name = "hooks" };
            th.SetApartmentState(System.Threading.ApartmentState.STA);
            th.Start();
            ready.WaitOne(5000);
            return ok;
        }

        IntPtr KeyProc(int n, IntPtr w, IntPtr l)
        {
            if (n >= 0)
            {
                try
                {
                    var k = (Native.KBDLLHOOKSTRUCT)Marshal.PtrToStructure(l, typeof(Native.KBDLLHOOKSTRUCT));
#if TESTINJECT
                    if (Key != null && k.vkCode == 0x77)   // 시험용 빌드: 다른 프로그램이 보낸 F8도 받기
#else
                    if ((k.flags & Native.LLKHF_INJECTED) == 0 && Key != null)
#endif
                    {
                        int msg = (int)w;
                        bool down = msg == Native.WM_KEYDOWN || msg == Native.WM_SYSKEYDOWN;
                        int vk = k.vkCode;
                        // 왼쪽/오른쪽 구분 키를 일반 키로
                        if (vk == (int)Keys.LControlKey) vk = (int)Keys.ControlKey;
                        else if (vk == (int)Keys.LShiftKey || vk == (int)Keys.RShiftKey) vk = (int)Keys.ShiftKey;
                        else if (vk == (int)Keys.LMenu) vk = (int)Keys.Menu;
                        Key(vk, down, k.time);
                    }
                }
                catch { }
            }
            return Native.CallNextHookEx(kh, n, w, l);
        }

        IntPtr MouseProc(int n, IntPtr w, IntPtr l)
        {
            if (n >= 0)
            {
                try
                {
                    var m = (Native.MSLLHOOKSTRUCT)Marshal.PtrToStructure(l, typeof(Native.MSLLHOOKSTRUCT));
                    if ((m.flags & Native.LLMHF_INJECTED) == 0) { if (Mouse != null) Mouse((int)w, m.pt.X, m.pt.Y, m.mouseData, m.time); }
                    else if (MouseInjected != null) MouseInjected((int)w, m.pt.X, m.pt.Y, m.time);
                }
                catch { }
            }
            return Native.CallNextHookEx(mh, n, w, l);
        }

        public void Dispose()
        {
            try { if (kh != IntPtr.Zero) Native.UnhookWindowsHookEx(kh); if (mh != IntPtr.Zero) Native.UnhookWindowsHookEx(mh); } catch { }
            kh = mh = IntPtr.Zero;
        }
    }

    // 화면에서 영역 고르기 (폰 버전과 같은 방식)
    // 찍힌 화면 위에서 드래그 → 모서리·가장자리로 크기, 가운데로 위치 조정 → 다시 찍기 / 취소 / 사용
    class CaptureForm : Form
    {
        Bitmap shot;
        public Rectangle Result;      // 화면 좌표
        public Bitmap Crop;
        Rectangle vs;
        readonly string hint;
        Rectangle sel = Rectangle.Empty;     // 폼 좌표
        int mode;                            // 0 없음 1 새로 그리기 2 이동 3 크기
        int handle; Point start; Rectangle org;
        Point mouse;
        bool showLoupe;
        Rectangle bAgain, bCancel, bOk, barRect;

        CaptureForm(string hint)
        {
            this.hint = hint;
            Grab();
            FormBorderStyle = FormBorderStyle.None;
            StartPosition = FormStartPosition.Manual;
            Bounds = vs;
            TopMost = true;
            ShowInTaskbar = false;
            DoubleBuffered = true;
            KeyPreview = true;
            Cursor = Cursors.Cross;
            KeyDown += OnKey;
        }

        void Grab()
        {
            vs = SystemInformation.VirtualScreen;
            if (shot != null) shot.Dispose();
            shot = Finder.Capture(vs);
        }

        void OnKey(object s, KeyEventArgs e)
        {
            if (e.KeyCode == Keys.Escape) { DialogResult = DialogResult.Cancel; Close(); return; }
            if (e.KeyCode == Keys.Enter) { Use(); return; }
            if (sel.IsEmpty) return;
            int d = e.Control ? 10 : 1;
            var r = sel;
            if (e.Shift)
            {
                if (e.KeyCode == Keys.Left) r.Width = Math.Max(2, r.Width - d);
                else if (e.KeyCode == Keys.Right) r.Width += d;
                else if (e.KeyCode == Keys.Up) r.Height = Math.Max(2, r.Height - d);
                else if (e.KeyCode == Keys.Down) r.Height += d;
                else return;
            }
            else
            {
                if (e.KeyCode == Keys.Left) r.X -= d; else if (e.KeyCode == Keys.Right) r.X += d;
                else if (e.KeyCode == Keys.Up) r.Y -= d; else if (e.KeyCode == Keys.Down) r.Y += d;
                else return;
            }
            sel = Fit(r); e.Handled = true; Invalidate();
        }

        Rectangle Fit(Rectangle r)
        {
            r.Width = Math.Min(r.Width, vs.Width); r.Height = Math.Min(r.Height, vs.Height);
            r.X = Math.Max(0, Math.Min(vs.Width - r.Width, r.X)); r.Y = Math.Max(0, Math.Min(vs.Height - r.Height, r.Y));
            return r;
        }

        int HS { get { return Th.P(9); } }
        // 0~7: 모서리·변 손잡이, -1 없음
        Point[] Handles(Rectangle r)
        {
            int cx = r.X + r.Width / 2, cy = r.Y + r.Height / 2;
            return new[] { new Point(r.Left, r.Top), new Point(cx, r.Top), new Point(r.Right, r.Top), new Point(r.Right, cy),
                           new Point(r.Right, r.Bottom), new Point(cx, r.Bottom), new Point(r.Left, r.Bottom), new Point(r.Left, cy) };
        }
        int HandleAt(Point p)
        {
            if (sel.IsEmpty) return -1;
            var hs = Handles(sel);
            for (int i = 0; i < 8; i++) if (Math.Abs(p.X - hs[i].X) <= HS && Math.Abs(p.Y - hs[i].Y) <= HS) return i;
            return -1;
        }

        void Use()
        {
            if (sel.Width < 3 || sel.Height < 3) return;
            Crop = shot.Clone(sel, PixelFormat.Format32bppArgb);
            Result = new Rectangle(sel.X + vs.X, sel.Y + vs.Y, sel.Width, sel.Height);
            DialogResult = DialogResult.OK; Close();
        }

        void Again()
        {
            Opacity = 0;
            Application.DoEvents();
            System.Threading.Thread.Sleep(300);
            Grab();
            Bounds = vs;
            sel = sel.IsEmpty ? sel : Fit(sel);
            Opacity = 1;
            Invalidate();
            Activate();
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (e.Button == MouseButtons.Right) { if (!sel.IsEmpty && mode == 0) { sel = Rectangle.Empty; Invalidate(); } else { DialogResult = DialogResult.Cancel; Close(); } return; }
            if (e.Button != MouseButtons.Left) return;
            if (!barRect.IsEmpty && barRect.Contains(e.Location))
            {
                if (bOk.Contains(e.Location)) Use();
                else if (bCancel.Contains(e.Location)) { DialogResult = DialogResult.Cancel; Close(); }
                else if (bAgain.Contains(e.Location)) Again();
                return;
            }
            start = e.Location; org = sel;
            handle = HandleAt(e.Location);
            if (handle >= 0) mode = 3;
            else if (!sel.IsEmpty && sel.Contains(e.Location)) mode = 2;
            else { mode = 1; sel = new Rectangle(e.Location, Size.Empty); }
            showLoupe = mode != 2;
            Invalidate();
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            mouse = e.Location;
            if (mode == 0)
            {
                int h = HandleAt(e.Location);
                Cursor = h == 0 || h == 4 ? Cursors.SizeNWSE : h == 2 || h == 6 ? Cursors.SizeNESW : h == 1 || h == 5 ? Cursors.SizeNS : h == 3 || h == 7 ? Cursors.SizeWE :
                         (!sel.IsEmpty && sel.Contains(e.Location)) ? Cursors.SizeAll : (!barRect.IsEmpty && barRect.Contains(e.Location)) ? Cursors.Hand : Cursors.Cross;
                return;
            }
            int dx = e.X - start.X, dy = e.Y - start.Y;
            if (mode == 1) sel = Rectangle.FromLTRB(Math.Min(start.X, e.X), Math.Min(start.Y, e.Y), Math.Max(start.X, e.X), Math.Max(start.Y, e.Y));
            else if (mode == 2) sel = Fit(new Rectangle(org.X + dx, org.Y + dy, org.Width, org.Height));
            else
            {
                int l = org.Left, t = org.Top, r = org.Right, b = org.Bottom;
                if (handle == 0 || handle == 6 || handle == 7) l += dx;
                if (handle == 2 || handle == 3 || handle == 4) r += dx;
                if (handle == 0 || handle == 1 || handle == 2) t += dy;
                if (handle == 4 || handle == 5 || handle == 6) b += dy;
                sel = Rectangle.FromLTRB(Math.Min(l, r), Math.Min(t, b), Math.Max(l, r), Math.Max(t, b));
            }
            sel.Intersect(new Rectangle(0, 0, vs.Width, vs.Height));
            Invalidate();
        }

        protected override void OnMouseUp(MouseEventArgs e)
        {
            if (mode == 1 && (sel.Width < 3 || sel.Height < 3)) sel = Rectangle.Empty;
            mode = 0; showLoupe = false;
            Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics;
            g.DrawImageUnscaled(shot, 0, 0);
            using (var dim = new SolidBrush(Color.FromArgb(sel.IsEmpty ? 70 : 130, 0, 0, 0)))
            {
                if (sel.IsEmpty) g.FillRectangle(dim, 0, 0, vs.Width, vs.Height);
                else
                {
                    var rg = new Region(new Rectangle(0, 0, vs.Width, vs.Height)); rg.Exclude(sel);
                    g.FillRegion(dim, rg); rg.Dispose();
                }
            }
            g.SmoothingMode = SmoothingMode.AntiAlias;
            if (!sel.IsEmpty)
            {
                using (var p1 = new Pen(Color.Black, 3)) g.DrawRectangle(p1, sel);
                using (var p2 = new Pen(Color.White, 1.5f)) g.DrawRectangle(p2, sel);
                // 3등분 선
                using (var p3 = new Pen(Color.FromArgb(110, 255, 255, 255), 1))
                    for (int i = 1; i < 3; i++)
                    {
                        g.DrawLine(p3, sel.X + sel.Width * i / 3, sel.Y, sel.X + sel.Width * i / 3, sel.Bottom);
                        g.DrawLine(p3, sel.X, sel.Y + sel.Height * i / 3, sel.Right, sel.Y + sel.Height * i / 3);
                    }
                foreach (var h in Handles(sel))
                {
                    var hr = new Rectangle(h.X - Th.P(5), h.Y - Th.P(5), Th.P(10), Th.P(10));
                    g.FillRectangle(Brushes.White, hr); g.DrawRectangle(Pens.Black, hr);
                }
                string sz = sel.Width + " × " + sel.Height;
                var tsz = TextRenderer.MeasureText(sz, Th.FB);
                var tr = new Rectangle(sel.X, Math.Max(0, sel.Y - tsz.Height - Th.P(10)), tsz.Width + Th.P(12), tsz.Height + Th.P(6));
                g.FillRectangle(new SolidBrush(Color.FromArgb(220, 0, 0, 0)), tr);
                TextRenderer.DrawText(g, sz, Th.FB, tr, Color.White, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
            }
            DrawBar(g);
            if (showLoupe) DrawLoupe(g);
        }

        void DrawBar(Graphics g)
        {
            var pr = Screen.PrimaryScreen.WorkingArea;
            int bw = Th.P(96), bh = Th.P(36), gap = Th.P(8);
            string tip = sel.IsEmpty ? hint : "모서리를 끌면 크기, 가운데를 끌면 위치 · 방향키로 1칸씩 (Shift: 크기)";
            var tsz = TextRenderer.MeasureText(tip, Th.FB);
            int w = Math.Max(tsz.Width + Th.P(32), bw * 3 + gap * 4);
            int h = tsz.Height + bh + Th.P(30);
            int x = pr.X - vs.X + (pr.Width - w) / 2;
            int y = pr.Y - vs.Y + pr.Height - h - Th.P(24);
            // 고른 영역과 겹치면 위로
            if (!sel.IsEmpty && new Rectangle(x, y, w, h).IntersectsWith(sel)) y = pr.Y - vs.Y + Th.P(30);
            barRect = new Rectangle(x, y, w, h);
            using (var b = new SolidBrush(Th.Panel)) using (var p = Th.Round(barRect, Th.P(12))) { g.FillPath(b, p); using (var pen = new Pen(Th.Text, 1.5f)) g.DrawPath(pen, p); }
            TextRenderer.DrawText(g, tip, Th.FB, new Rectangle(x, y + Th.P(8), w, tsz.Height), Th.Text, TextFormatFlags.HorizontalCenter);
            int by = y + tsz.Height + Th.P(18);
            int bx = x + (w - (bw * 3 + gap * 2)) / 2;
            bAgain = new Rectangle(bx, by, bw, bh); bCancel = new Rectangle(bx + bw + gap, by, bw, bh); bOk = new Rectangle(bx + (bw + gap) * 2, by, bw, bh);
            Pill(g, bAgain, "다시 찍기", false, true);
            Pill(g, bCancel, "취소", false, true);
            Pill(g, bOk, "✔ 사용", true, !sel.IsEmpty);
        }

        static void Pill(Graphics g, Rectangle r, string t, bool primary, bool enabled)
        {
            Color bg = primary ? Th.Text : Th.Panel2, fg = primary ? Th.Bg : Th.Text;
            if (!enabled) { bg = Th.Mix(bg, Th.Panel, 0.6); fg = Th.Mix(fg, Th.Panel, 0.5); }
            using (var b = new SolidBrush(bg)) using (var p = Th.Round(r, r.Height / 2f)) { g.FillPath(b, p); if (!primary) using (var pen = new Pen(Th.Line)) g.DrawPath(pen, p); }
            TextRenderer.DrawText(g, t, Th.FB, r, fg, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
        }

        // 손가락(커서) 근처를 크게 보여 주는 돋보기
        void DrawLoupe(Graphics g)
        {
            int n = 15, z = Th.P(9), size = n * z;
            var src = new Rectangle(mouse.X - n / 2, mouse.Y - n / 2, n, n);
            int lx = mouse.X + Th.P(24), ly = mouse.Y + Th.P(24);
            if (lx + size > vs.Width) lx = mouse.X - Th.P(24) - size;
            if (ly + size + Th.P(22) > vs.Height) ly = mouse.Y - Th.P(24) - size - Th.P(22);
            var dst = new Rectangle(lx, ly, size, size);
            var old = g.InterpolationMode; var opm = g.PixelOffsetMode;
            g.InterpolationMode = InterpolationMode.NearestNeighbor; g.PixelOffsetMode = PixelOffsetMode.Half;
            g.FillRectangle(Brushes.Black, dst);
            g.DrawImage(shot, dst, src, GraphicsUnit.Pixel);
            g.InterpolationMode = old; g.PixelOffsetMode = opm;
            int c = n / 2 * z;
            using (var p = new Pen(Color.FromArgb(200, 255, 255, 255), 1)) { g.DrawRectangle(p, lx + c, ly + c, z, z); }
            using (var p = new Pen(Color.Black, 3)) g.DrawRectangle(p, dst);
            using (var p = new Pen(Color.White, 1.5f)) g.DrawRectangle(p, dst);
            string pos = (mouse.X + vs.X) + ", " + (mouse.Y + vs.Y);
            var tr = new Rectangle(lx, ly + size + Th.P(2), size, Th.P(20));
            g.FillRectangle(new SolidBrush(Color.FromArgb(220, 0, 0, 0)), tr);
            TextRenderer.DrawText(g, pos, Th.FS, tr, Color.White, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing && shot != null) shot.Dispose();
            base.Dispose(disposing);
        }

        // 영역 고르기. 이미지도 같이 돌려줌
        public static bool Busy;
        public static bool Pick(Form hideMe, string hint, out Rectangle rect, out Bitmap crop)
        {
            rect = Rectangle.Empty; crop = null;
            Busy = true;
            double op = hideMe != null ? hideMe.Opacity : 1;
            Form main = hideMe != null && hideMe.Owner != null ? hideMe.Owner : (hideMe == null ? MainForm.Instance : null);
            FormWindowState ms = main != null ? main.WindowState : FormWindowState.Normal;
            if (Floating.I != null) Floating.I.HideTemp();
            try
            {
                if (hideMe != null) hideMe.Opacity = 0;
                if (main != null) main.WindowState = FormWindowState.Minimized;
                Application.DoEvents();
                System.Threading.Thread.Sleep(300);
                using (var f = new CaptureForm(hint))
                {
                    if (f.ShowDialog() == DialogResult.OK)
                    {
                        rect = f.Result; crop = f.Crop; return true;
                    }
                }
            }
            finally
            {
                Busy = false;
                if (Floating.I != null) Floating.I.RestoreTemp();
                if (main != null) main.WindowState = ms;
                if (hideMe != null && !hideMe.IsDisposed) { hideMe.Opacity = op; hideMe.Activate(); }
            }
            return false;
        }
    }
}
