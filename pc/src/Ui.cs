using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace KeyMacroPro
{
    static class Th
    {
        public static Color BackOf(Control c)
        {
            for (var p = c.Parent; p != null; p = p.Parent)
                if (p.BackColor.A == 255) return p.BackColor;
            return Panel;
        }
        // 검정·흰색 두 가지 (윈도우 설정 따라가기 / 밝게 / 어둡게)
        public static bool Dark = true;
        public static Color Bg = Color.FromArgb(18, 18, 18);
        public static Color Panel = Color.FromArgb(28, 28, 28);
        public static Color Panel2 = Color.FromArgb(40, 40, 40);
        public static Color Line = Color.FromArgb(62, 62, 62);
        public static Color Text = Color.FromArgb(242, 242, 242);
        public static Color Sub = Color.FromArgb(150, 150, 150);
        public static Color Good, Bad, Warn, Info, Accent, AccentDim, Alt;
        public static readonly Color Rec = Color.FromArgb(229, 57, 53);   // 녹화 표시만 빨강
        public static readonly string[] ThemeNames = { "시스템 따라가기", "밝게", "어둡게" };
        static Th() { SetTheme(0); }

        public static bool SystemDark()
        {
            try
            {
                using (var k = Microsoft.Win32.Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"))
                {
                    object v = k == null ? null : k.GetValue("AppsUseLightTheme");
                    if (v is int) return (int)v == 0;
                }
            }
            catch { }
            return true;
        }

        public static void SetTheme(int mode)
        {
            Dark = mode == 2 || (mode != 1 && SystemDark());
            if (Dark)
            {
                Bg = Color.FromArgb(18, 18, 18); Panel = Color.FromArgb(28, 28, 28); Panel2 = Color.FromArgb(40, 40, 40);
                Line = Color.FromArgb(62, 62, 62); Text = Color.FromArgb(242, 242, 242); Sub = Color.FromArgb(150, 150, 150);
            }
            else
            {
                Bg = Color.FromArgb(242, 242, 242); Panel = Color.White; Panel2 = Color.FromArgb(234, 234, 234);
                Line = Color.FromArgb(208, 208, 208); Text = Color.FromArgb(17, 17, 17); Sub = Color.FromArgb(110, 110, 110);
            }
            Accent = Good = Bad = Warn = Info = Text;
            AccentDim = Mix(Panel, Text, 0.2);
            Alt = Mix(Panel, Panel2, 0.5);
        }

        // 바탕색 위에 읽히는 글자색
        public static Color On(Color c) { return (c.R * 299 + c.G * 587 + c.B * 114) / 1000 > 140 ? Color.FromArgb(17, 17, 17) : Color.FromArgb(242, 242, 242); }
        public static Color Hover(Color c) { return Mix(c, On(c), 0.12); }
        public static Color Press(Color c) { return Mix(c, On(c), 0.24); }

        public static Color Mix(Color a, Color b, double t)
        {
            return Color.FromArgb((int)(a.R * (1 - t) + b.R * t), (int)(a.G * (1 - t) + b.G * t), (int)(a.B * (1 - t) + b.B * t));
        }

        public static float Scale = 1f;
        public static int P(int v) { return (int)Math.Round(v * Scale); }

        public static Font F = new Font("Malgun Gothic", 9.5f);
        public static Font FB = new Font("Malgun Gothic", 9.5f, FontStyle.Bold);
        public static Font FS = new Font("Malgun Gothic", 8.5f);
        public static Font FT = new Font("Malgun Gothic", 13f, FontStyle.Bold);
        public static Font FM = new Font("Consolas", 10f);

        public static GraphicsPath Round(RectangleF r, float rad)
        {
            var p = new GraphicsPath();
            float d = Math.Min(rad * 2, Math.Min(r.Width, r.Height));
            if (d <= 0) { p.AddRectangle(r); return p; }
            p.AddArc(r.X, r.Y, d, d, 180, 90);
            p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
            p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            p.CloseFigure();
            return p;
        }

        public static void StyleGrid(DataGridView g)
        {
            g.BackgroundColor = Panel;
            g.BorderStyle = BorderStyle.None;
            g.GridColor = Line;
            g.EnableHeadersVisualStyles = false;
            g.ColumnHeadersDefaultCellStyle.BackColor = Panel2;
            g.ColumnHeadersDefaultCellStyle.ForeColor = Sub;
            g.ColumnHeadersDefaultCellStyle.Font = FB;
            g.ColumnHeadersDefaultCellStyle.SelectionBackColor = Panel2;
            g.ColumnHeadersDefaultCellStyle.Padding = new Padding(P(4), 0, 0, 0);
            g.ColumnHeadersBorderStyle = DataGridViewHeaderBorderStyle.None;
            g.ColumnHeadersHeight = P(32);
            g.ColumnHeadersHeightSizeMode = DataGridViewColumnHeadersHeightSizeMode.DisableResizing;
            g.DefaultCellStyle.BackColor = Panel;
            g.DefaultCellStyle.ForeColor = Text;
            g.DefaultCellStyle.Font = F;
            g.DefaultCellStyle.SelectionBackColor = AccentDim;
            g.DefaultCellStyle.SelectionForeColor = Text;
            g.DefaultCellStyle.Padding = new Padding(P(4), 0, P(4), 0);
            g.AlternatingRowsDefaultCellStyle.BackColor = Alt;
            g.RowHeadersVisible = false;
            g.RowTemplate.Height = P(30);
            g.CellBorderStyle = DataGridViewCellBorderStyle.SingleHorizontal;
            g.AllowUserToAddRows = false;
            g.AllowUserToDeleteRows = false;
            g.AllowUserToResizeRows = false;
            g.SelectionMode = DataGridViewSelectionMode.FullRowSelect;
            g.MultiSelect = true;
            g.ReadOnly = true;
            g.AutoSizeColumnsMode = DataGridViewAutoSizeColumnsMode.Fill;
            typeof(DataGridView).GetProperty("DoubleBuffered", System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic)
                .SetValue(g, true, null);
        }

        public static Label L(string text, Font f = null, Color? c = null)
        {
            return new Label { Text = text, AutoSize = true, Font = f ?? F, ForeColor = c ?? Text, BackColor = Color.Transparent, Margin = new Padding(P(2), P(6), P(6), P(2)) };
        }

        public static TextBox Box(string text = "", int w = 160)
        {
            return new TextBox { Text = text, Width = P(w), BackColor = Panel2, ForeColor = Text, BorderStyle = BorderStyle.FixedSingle, Font = F, Margin = new Padding(P(2), P(3), P(6), P(3)) };
        }

        public static ComboBox Combo(string[] items, int sel, int w = 160)
        {
            var c = new DarkCombo { Width = P(w), Margin = new Padding(P(2), P(3), P(6), P(3)) };
            c.Items.AddRange(items);
            if (sel >= 0 && sel < items.Length) c.SelectedIndex = sel;
            return c;
        }
    }

    // 어두운·밝은 테마에 맞춘 고르기 칸 (윈도우 기본 회색 화살표 대신 직접 그림)
    class DarkCombo : ComboBox
    {
        public DarkCombo()
        {
            DropDownStyle = ComboBoxStyle.DropDownList;
            FlatStyle = FlatStyle.Flat;
            DrawMode = DrawMode.OwnerDrawFixed;
            BackColor = Th.Panel2; ForeColor = Th.Text; Font = Th.F;
            ItemHeight = Math.Max(Th.P(22), Font.Height + Th.P(6));
            Cursor = Cursors.Hand;
        }
        protected override void OnDrawItem(DrawItemEventArgs e)
        {
            if (e.Index < 0) return;
            bool edit = (e.State & DrawItemState.ComboBoxEdit) != 0;
            bool sel = (e.State & DrawItemState.Selected) != 0 && !edit;
            using (var b = new SolidBrush(sel ? Th.AccentDim : Th.Panel2)) e.Graphics.FillRectangle(b, e.Bounds);
            var r = new Rectangle(e.Bounds.X + Th.P(6), e.Bounds.Y, e.Bounds.Width - Th.P(8), e.Bounds.Height);
            TextRenderer.DrawText(e.Graphics, Convert.ToString(Items[e.Index]), Font, r, Th.Text, TextFormatFlags.VerticalCenter | TextFormatFlags.Left | TextFormatFlags.EndEllipsis | TextFormatFlags.NoPrefix);
        }
        protected override void WndProc(ref Message m)
        {
            base.WndProc(ref m);
            if (m.Msg != 0xF || !IsHandleCreated) return;   // WM_PAINT 뒤에 테두리·화살표 덧그리기
            using (var g = Graphics.FromHwnd(Handle))
            {
                int w = Th.P(20);
                var ar = new Rectangle(Width - w - 1, 1, w, Height - 2);
                using (var b = new SolidBrush(Th.Panel2)) g.FillRectangle(b, ar);
                g.SmoothingMode = SmoothingMode.AntiAlias;
                float cx = ar.X + ar.Width / 2f, cy = ar.Y + ar.Height / 2f, s = Th.P(4);
                using (var p = new Pen(Enabled ? Th.Text : Th.Sub, Math.Max(1.5f, Th.Scale * 1.6f)))
                { p.StartCap = p.EndCap = LineCap.Round; g.DrawLines(p, new[] { new PointF(cx - s, cy - s / 2), new PointF(cx, cy + s / 2), new PointF(cx + s, cy - s / 2) }); }
                g.SmoothingMode = SmoothingMode.None;
                using (var p = new Pen(Focused ? Th.Text : Th.Line)) g.DrawRectangle(p, 0, 0, Width - 1, Height - 1);
            }
        }
        protected override void OnGotFocus(EventArgs e) { base.OnGotFocus(e); Invalidate(); }
        protected override void OnLostFocus(EventArgs e) { base.OnLostFocus(e); Invalidate(); }
    }

    class Btn : Button
    {
        Color baseC;
        public Btn(string text, Color? c = null, int w = 0)
        {
            Text = text;
            baseC = c ?? Th.Panel2;
            FlatStyle = FlatStyle.Flat;
            FlatAppearance.BorderSize = 0;
            FlatAppearance.MouseOverBackColor = Th.Hover(baseC);
            FlatAppearance.MouseDownBackColor = Th.Press(baseC);
            BackColor = baseC;
            ForeColor = Th.On(baseC);
            Font = Th.FB;
            Cursor = Cursors.Hand;
            Height = Th.P(32);
            if (w > 0) Width = Th.P(w); else { AutoSize = true; AutoSizeMode = AutoSizeMode.GrowAndShrink; MinimumSize = new Size(Th.P(40), Th.P(32)); }
            Padding = new Padding(Th.P(8), 0, Th.P(8), 0);
            Margin = new Padding(Th.P(3));
            UseVisualStyleBackColor = false;
        }
        public void SetColor(Color c)
        {
            baseC = c; BackColor = c; ForeColor = Th.On(c);
            FlatAppearance.MouseOverBackColor = Th.Hover(c);
            FlatAppearance.MouseDownBackColor = Th.Press(c);
        }
        protected override bool ShowFocusCues { get { return false; } }
    }

    // 켜고 끄는 스위치
    class Switch : Control
    {
        bool on;
        public event EventHandler Changed;
        public Switch(bool value = false)
        {
            on = value;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.SupportsTransparentBackColor | ControlStyles.ResizeRedraw, true);
            Size = new Size(Th.P(46), Th.P(24));
            Cursor = Cursors.Hand;
            BackColor = Color.Transparent;
            Margin = new Padding(Th.P(2), Th.P(4), Th.P(8), Th.P(4));
        }
        public bool On
        {
            get { return on; }
            set { if (on == value) return; on = value; Invalidate(); var h = Changed; if (h != null) h(this, EventArgs.Empty); }
        }
        protected override void OnClick(EventArgs e) { On = !On; base.OnClick(e); }
        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias;
            var r = new RectangleF(1, 1, Width - 3, Height - 3);
            using (var p = Th.Round(r, r.Height / 2))
            using (var b = new SolidBrush(on ? Th.Accent : Th.Line)) g.FillPath(b, p);
            float d = r.Height - 6;
            float x = on ? r.Right - d - 3 : r.X + 3;
            using (var b = new SolidBrush(on ? Th.Bg : Color.White)) g.FillEllipse(b, x, r.Y + 3, d, d);
        }
    }

    // − 숫자 + 입력칸
    class NumBox : Panel
    {
        readonly TextBox tb;
        readonly Button minus, plus;
        int val;
        public int Min = 0, Max = 999999, Step = 1;
        public event EventHandler Changed;
        readonly Timer rep = new Timer();
        int repDir, repCount;

        public NumBox(int value, int min = 0, int max = 999999, int step = 1, int w = 130)
        {
            Min = min; Max = max; Step = step;
            Size = new Size(Th.P(w), Th.P(28));
            BackColor = Th.Panel2;
            Margin = new Padding(Th.P(2), Th.P(3), Th.P(6), Th.P(3));
            minus = MkBtn("−", -1); plus = MkBtn("+", 1);
            minus.Dock = DockStyle.Left; plus.Dock = DockStyle.Right;
            tb = new TextBox { BorderStyle = BorderStyle.None, BackColor = Th.Panel2, ForeColor = Th.Text, Font = Th.FB, TextAlign = HorizontalAlignment.Center };
            var holder = new Panel { Dock = DockStyle.Fill, BackColor = Th.Panel2, Padding = new Padding(0, Th.P(5), 0, 0) };
            tb.Dock = DockStyle.Top;
            holder.Controls.Add(tb);
            Controls.Add(holder); Controls.Add(minus); Controls.Add(plus);
            tb.TextChanged += (s, e) =>
            {
                int v;
                if (int.TryParse(tb.Text, out v)) { v = Math.Max(Min, Math.Min(Max, v)); if (v != val) { val = v; Fire(); } }
            };
            tb.Leave += (s, e) => { tb.Text = val.ToString(); };
            tb.KeyDown += (s, e) => { if (e.KeyCode == Keys.Up) Bump(1); else if (e.KeyCode == Keys.Down) Bump(-1); };
            tb.MouseWheel += (s, e) => Bump(e.Delta > 0 ? 1 : -1);
            rep.Tick += (s, e) => { repCount++; rep.Interval = repCount > 10 ? 30 : 80; Bump(repDir * (repCount > 25 ? 10 : 1)); };
            Value = value;
        }

        Button MkBtn(string t, int dir)
        {
            var b = new Button { Text = t, Width = Th.P(28), FlatStyle = FlatStyle.Flat, BackColor = Th.Line, ForeColor = Th.Text, Font = Th.FB, TabStop = false, Cursor = Cursors.Hand };
            b.FlatAppearance.BorderSize = 0;
            b.FlatAppearance.MouseOverBackColor = Th.Hover(Th.Line);
            b.MouseDown += (s, e) => { Bump(dir); repDir = dir; repCount = 0; rep.Interval = 400; rep.Start(); };
            b.MouseUp += (s, e) => rep.Stop();
            b.MouseLeave += (s, e) => rep.Stop();
            return b;
        }

        void Bump(int n) { Value = val + n * Step; }
        void Fire() { var h = Changed; if (h != null) h(this, EventArgs.Empty); }

        public int Value
        {
            get { return val; }
            set
            {
                int v = Math.Max(Min, Math.Min(Max, value));
                bool ch = v != val; val = v;
                if (tb.Text != v.ToString()) tb.Text = v.ToString();
                if (ch) Fire();
            }
        }
    }

    // 키 누르면 그 키가 들어가는 칸
    class KeyBox : Control
    {
        public static bool Capturing;
        public int Vk; public bool Ctrl, Shift, Alt;
        public bool AllowMods = true;
        public event EventHandler Changed;
        bool pendingMod; int modVk;

        public KeyBox(int vk = 0, int w = 150)
        {
            Vk = vk;
            SetStyle(ControlStyles.Selectable | ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint, true);
            Size = new Size(Th.P(w), Th.P(28));
            TabStop = true;
            Cursor = Cursors.Hand;
            Font = Th.FB;
            Margin = new Padding(Th.P(2), Th.P(3), Th.P(6), Th.P(3));
        }

        public void Set(int vk, bool c, bool s, bool a) { Vk = vk; Ctrl = c; Shift = s; Alt = a; Invalidate(); }

        Rectangle ClearRect { get { return new Rectangle(Width - Th.P(24), 0, Th.P(24), Height); } }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            if (Focused && ClearRect.Contains(e.Location) && Vk != 0) { Vk = 0; Ctrl = Shift = Alt = false; Done(); return; }
            if (!Focused) { Focus(); return; }
            Keys k = e.Button == MouseButtons.Middle ? Keys.MButton : e.Button == MouseButtons.XButton1 ? Keys.XButton1 :
                     e.Button == MouseButtons.XButton2 ? Keys.XButton2 : Keys.None;
            if (k != Keys.None) { Vk = (int)k; Ctrl = Shift = Alt = false; Done(); }
            base.OnMouseDown(e);
        }

        protected override void OnGotFocus(EventArgs e) { Capturing = true; Invalidate(); base.OnGotFocus(e); }
        protected override void OnLostFocus(EventArgs e) { Capturing = false; pendingMod = false; Invalidate(); base.OnLostFocus(e); }

        static bool IsMod(Keys k)
        {
            return k == Keys.ControlKey || k == Keys.ShiftKey || k == Keys.Menu || k == Keys.LControlKey || k == Keys.RControlKey ||
                   k == Keys.LShiftKey || k == Keys.RShiftKey || k == Keys.LMenu || k == Keys.RMenu;
        }

        protected override bool IsInputKey(Keys keyData) { return true; }

        protected override bool ProcessCmdKey(ref Message msg, Keys keyData)
        {
            if (msg.Msg == Native.WM_KEYDOWN || msg.Msg == Native.WM_SYSKEYDOWN)
            {
                Keys k = keyData & Keys.KeyCode;
                if (IsMod(k)) { pendingMod = true; modVk = (int)k; Invalidate(); return true; }
                pendingMod = false;
                Vk = (int)k;
                Ctrl = AllowMods && (keyData & Keys.Control) != 0;
                Shift = AllowMods && (keyData & Keys.Shift) != 0;
                Alt = AllowMods && (keyData & Keys.Alt) != 0;
                Done();
                return true;
            }
            return base.ProcessCmdKey(ref msg, keyData);
        }

        protected override void OnKeyUp(KeyEventArgs e)
        {
            if (pendingMod && IsMod(e.KeyCode))
            {
                pendingMod = false;
                Vk = modVk; Ctrl = Shift = Alt = false;
                Done();
            }
            base.OnKeyUp(e);
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == Native.WM_SYSKEYUP || m.Msg == Native.WM_KEYUP)
            {
                Keys k = (Keys)(int)m.WParam;
                if (pendingMod && IsMod(k)) { pendingMod = false; Vk = modVk; Ctrl = Shift = Alt = false; Done(); return; }
            }
            base.WndProc(ref m);
        }

        void Done()
        {
            Invalidate();
            var h = Changed; if (h != null) h(this, EventArgs.Empty);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Th.BackOf(this));
            var r = new RectangleF(0.5f, 0.5f, Width - 1.5f, Height - 1.5f);
            using (var p = Th.Round(r, Th.P(5)))
            {
                using (var b = new SolidBrush(Focused ? Th.AccentDim : Th.Panel2)) g.FillPath(b, p);
                using (var pen = new Pen(Focused ? Th.Accent : Th.Line, 1.2f)) g.DrawPath(pen, p);
            }
            string t = Focused ? (pendingMod ? KeyName.Base(modVk) + " + ..." : (Vk == 0 ? "키를 누르세요" : KeyName.Of(Vk, Ctrl, Shift, Alt))) : KeyName.Of(Vk, Ctrl, Shift, Alt);
            var tr = new Rectangle(Th.P(8), 0, Width - Th.P(34), Height);
            TextRenderer.DrawText(g, t, Font, tr, Vk == 0 && !Focused ? Th.Sub : Th.Text, TextFormatFlags.VerticalCenter | TextFormatFlags.Left | TextFormatFlags.EndEllipsis);
            if (Vk != 0) TextRenderer.DrawText(g, "✕", Th.FS, ClearRect, Th.Sub, TextFormatFlags.VerticalCenter | TextFormatFlags.HorizontalCenter);
            else TextRenderer.DrawText(g, "⌨", Th.FS, ClearRect, Th.Sub, TextFormatFlags.VerticalCenter | TextFormatFlags.HorizontalCenter);
        }
    }

    // 색 칸
    class Swatch : Control
    {
        public Color C = Color.Black;
        public Swatch(int w = 28) { Size = new Size(Th.P(w), Th.P(26)); SetStyle(ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint, true); Margin = new Padding(Th.P(2), Th.P(4), Th.P(6), Th.P(2)); }
        protected override void OnPaint(PaintEventArgs e)
        {
            e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            e.Graphics.Clear(Th.BackOf(this));
            using (var p = Th.Round(new RectangleF(1, 1, Width - 3, Height - 3), Th.P(5)))
            {
                using (var b = new SolidBrush(C)) e.Graphics.FillPath(b, p);
                using (var pen = new Pen(Th.Line, 1.5f)) e.Graphics.DrawPath(pen, p);
            }
        }
    }

    // 카드 모양 묶음
    class Card : Panel
    {
        public string Title;
        public Card(string title = null)
        {
            Title = title;
            BackColor = Th.Panel;
            Padding = new Padding(Th.P(12), Th.P(title != null ? 34 : 10), Th.P(12), Th.P(10));
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint | ControlStyles.ResizeRedraw, true);
        }
        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            if (Title != null)
            {
                var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias;
                using (var b = new SolidBrush(Th.Accent)) g.FillRectangle(b, Th.P(12), Th.P(12), Th.P(4), Th.P(16));
                TextRenderer.DrawText(g, Title, Th.FB, new Point(Th.P(22), Th.P(10)), Th.Text);
            }
        }
    }

    // 줄 단위로 쌓는 폼 영역
    class Flow : FlowLayoutPanel
    {
        public Flow(bool down = false)
        {
            FlowDirection = down ? FlowDirection.TopDown : FlowDirection.LeftToRight;
            WrapContents = !down;
            AutoSize = true;
            AutoSizeMode = AutoSizeMode.GrowAndShrink;
            BackColor = Color.Transparent;
            Margin = new Padding(0, Th.P(2), 0, Th.P(2));
        }
        public Flow Add(params Control[] cs) { Controls.AddRange(cs); return this; }
    }

    // 화면 위 작은 알림창 (클릭 통과)
    class Hud : Form
    {
        string text = "";
        Color dot = Color.Lime;
        readonly Timer hide = new Timer();
        public Hud()
        {
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            TopMost = true;
            StartPosition = FormStartPosition.Manual;
            BackColor = Th.Panel;
            Opacity = 0.92;
            Font = Th.FB;
            Size = new Size(Th.P(260), Th.P(34));
            SetStyle(ControlStyles.OptimizedDoubleBuffer | ControlStyles.AllPaintingInWmPaint, true);
            hide.Tick += (s, e) => { hide.Stop(); Hide(); };
        }
        protected override bool ShowWithoutActivation { get { return true; } }
        protected override CreateParams CreateParams
        {
            get { var cp = base.CreateParams; cp.ExStyle |= 0x80000 | 0x20 | 0x80 | 0x08000000; return cp; }
        }
        public void Show(string t, Color c, int autoHideMs = 0)
        {
            if (Visible && t == text && c == dot && autoHideMs == 0) return;
            text = t; dot = c; BackColor = Th.Panel;
            using (var g = CreateGraphics())
            {
                var sz = TextRenderer.MeasureText(g, t, Font);
                Width = Math.Min(Th.P(520), sz.Width + Th.P(44));
            }
            var wa = Screen.PrimaryScreen.WorkingArea;
            Location = new Point(wa.Right - Width - Th.P(16), wa.Top + Th.P(16));
            Invalidate();
            if (!Visible) base.Show();
            hide.Stop();
            if (autoHideMs > 0) { hide.Interval = autoHideMs; hide.Start(); }
        }
        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias;
            using (var pen = new Pen(Th.Text, 1.5f)) g.DrawRectangle(pen, 1, 1, Width - 3, Height - 3);
            using (var b = new SolidBrush(dot)) g.FillEllipse(b, Th.P(12), Height / 2 - Th.P(5), Th.P(10), Th.P(10));
            TextRenderer.DrawText(g, text, Font, new Rectangle(Th.P(30), 0, Width - Th.P(34), Height), Th.Text, TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
        }
    }
}
