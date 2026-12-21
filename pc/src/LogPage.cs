using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Windows.Forms;

namespace KeyMacroPro
{
    // 「기록」 탭: 실행할 때마다 몇 바퀴 돌았는지, 어디서 왜 멈췄는지, 멈춘 순간 화면
    class LogPage
    {
        readonly MainForm main;
        readonly Store st;
        Settings S { get { return st.Settings; } }
        DataGridView grid;
        Label today, detail;
        PictureBox pic;
        Btn openShot;
        List<RunRec> shown = new List<RunRec>();
        bool stale = true;
        public bool Visible;

        public LogPage(MainForm m, Store s) { main = m; st = s; RunLog.Added += () => { stale = true; if (Visible) main.Later(Refresh); }; }

        public void Build(Control page)
        {
            var root = new TableLayoutPanel { Dock = DockStyle.Fill, RowCount = 2, ColumnCount = 1, BackColor = Th.Bg };
            root.RowStyles.Add(new RowStyle(SizeType.Absolute, Th.P(104)));
            root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            page.Controls.Add(root);

            // --- 오늘 요약 ---
            var top = new Card("오늘") { Dock = DockStyle.Fill, Margin = new Padding(0, 0, 0, Th.P(8)) };
            today = Th.L("", new Font(Th.FB.FontFamily, 11f, FontStyle.Bold), Th.Text);
            today.Location = new Point(Th.P(14), Th.P(40)); today.AutoSize = true;
            var right = new FlowLayoutPanel { Dock = DockStyle.Right, FlowDirection = FlowDirection.RightToLeft, AutoSize = true, BackColor = Color.Transparent, WrapContents = false, Padding = new Padding(0, Th.P(2), 0, 0) };
            var clear = new Btn("기록 모두 지우기", Th.Line);
            clear.Click += (s, e) =>
            {
                if (!Ask.Yes("기록 지우기", "실행 기록과 멈춘 순간 사진을 모두 지울까요? 되돌릴 수 없어요.", "모두 지우기")) return;
                RunLog.Clear(); Refresh();
            };
            var folder = new Btn("📁 기록 폴더", Th.Line);
            folder.Click += (s, e) => { try { Process.Start("explorer.exe", "\"" + RunLog.Dir + "\""); } catch { } };
            var sw = new Switch(S.LogRuns) { Margin = new Padding(Th.P(4), Th.P(9), Th.P(10), 0) };
            sw.Changed += (s, e) => { S.LogRuns = sw.On; main.MarkDirty(); };
            var swl = Th.L("기록 남기기", Th.FS, Th.Sub); swl.Margin = new Padding(Th.P(8), Th.P(12), 0, 0);
            right.Controls.Add(clear); right.Controls.Add(folder); right.Controls.Add(sw); right.Controls.Add(swl);
            top.Controls.Add(right); top.Controls.Add(today);
            root.Controls.Add(top, 0, 0);

            // --- 목록 + 자세히 ---
            var split = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 1, BackColor = Th.Bg, Margin = Padding.Empty };
            split.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 58));
            split.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 42));
            split.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
            root.Controls.Add(split, 0, 1);

            var lc = new Card("실행 기록 (최근 500번)") { Dock = DockStyle.Fill, Margin = new Padding(0, 0, Th.P(6), 0) };
            grid = new DataGridView { Dock = DockStyle.Fill };
            Th.StyleGrid(grid);
            grid.MultiSelect = false;
            grid.Columns.Add("at", "시각"); grid.Columns.Add("name", "이름"); grid.Columns.Add("dur", "걸린 시간");
            grid.Columns.Add("pass", "바퀴"); grid.Columns.Add("res", "결과");
            grid.Columns[0].FillWeight = 24; grid.Columns[1].FillWeight = 40; grid.Columns[2].FillWeight = 18; grid.Columns[3].FillWeight = 12; grid.Columns[4].FillWeight = 22;
            grid.Columns[3].DefaultCellStyle.Alignment = DataGridViewContentAlignment.MiddleRight;
            grid.Columns[3].HeaderCell.Style.Alignment = DataGridViewContentAlignment.MiddleRight;
            foreach (DataGridViewColumn c in grid.Columns) c.SortMode = DataGridViewColumnSortMode.NotSortable;
            grid.SelectionChanged += (s, e) => ShowDetail();
            grid.CellDoubleClick += (s, e) => OpenShot();
            lc.Controls.Add(grid);
            split.Controls.Add(lc, 0, 0);

            var dc = new Card("자세히") { Dock = DockStyle.Fill, Margin = new Padding(Th.P(6), 0, 0, 0) };
            detail = Th.L("기록을 고르면 여기 나와요.", Th.F, Th.Sub);
            detail.Dock = DockStyle.Top; detail.AutoSize = false; detail.Height = Th.P(128);
            openShot = new Btn("🖼 사진 크게 보기", Th.Line) { Dock = DockStyle.Bottom, Height = Th.P(34), Visible = false };
            openShot.Click += (s, e) => OpenShot();
            pic = new PictureBox { Dock = DockStyle.Fill, SizeMode = PictureBoxSizeMode.Zoom, BackColor = Th.Panel2, Cursor = Cursors.Hand };
            pic.Click += (s, e) => OpenShot();
            dc.Controls.Add(pic); dc.Controls.Add(openShot); dc.Controls.Add(detail);
            split.Controls.Add(dc, 1, 0);
        }

        public void Refresh()
        {
            if (grid == null) return;
            if (!stale) return;
            stale = false;
            var all = RunLog.All();
            all.Reverse();
            shown = all;

            // 오늘 요약
            int runs = 0, loops = 0, bad = 0; double sec = 0;
            var d0 = DateTime.Today;
            foreach (var r in all)
            {
                if (r.Time < d0) continue;
                runs++; loops += r.Passes; sec += r.Sec;
                if (r.Res >= 2) bad++;
            }
            today.Text = runs == 0 ? "오늘은 아직 실행한 기록이 없어요"
                : "실행 " + runs + "번 · " + loops.ToString("N0") + "바퀴 · " + RunLog.Dur(sec) + (bad > 0 ? " · 멈춤 " + bad + "번 (조건·문제)" : " · 문제 없음");
            today.ForeColor = bad > 0 ? Th.Warn : Th.Text;

            grid.SuspendLayout();
            grid.Rows.Clear();
            foreach (var r in all)
            {
                var t = r.Time;
                string at = t.Date == d0 ? t.ToString("HH:mm:ss") : t.ToString("MM-dd HH:mm");
                int i = grid.Rows.Add(at, (r.Kind == 1 ? "◉ " : "") + r.Name, RunLog.Dur(r.Sec), r.Passes.ToString("N0"), RunLog.ResName(r.Res) + (string.IsNullOrEmpty(r.Shot) ? "" : " 🖼"));
                grid.Rows[i].Cells[4].Style.ForeColor = r.Res == 3 ? Th.Bad : r.Res == 2 ? Th.Warn : r.Res == 1 ? Th.Sub : Th.Good;
                grid.Rows[i].Tag = r;
            }
            grid.ResumeLayout();
            if (grid.Rows.Count > 0) { grid.Rows[0].Selected = true; }
            ShowDetail();
        }

        public void Show() { Visible = true; Refresh(); }

        RunRec Cur { get { return grid.SelectedRows.Count > 0 ? grid.SelectedRows[0].Tag as RunRec : null; } }

        void ShowDetail()
        {
            var r = Cur;
            if (pic.Image != null) { var old = pic.Image; pic.Image = null; old.Dispose(); }
            if (r == null) { detail.Text = "기록을 고르면 여기 나와요."; detail.ForeColor = Th.Sub; openShot.Visible = false; pic.Visible = false; return; }
            var lines = new List<string>();
            lines.Add((r.Kind == 1 ? "과녁 실행" : "매크로") + "  " + r.Name);
            lines.Add("시작 " + r.At + "  ·  " + RunLog.Dur(r.Sec));
            lines.Add("바퀴 " + r.Passes.ToString("N0") + (r.Kind == 0 && (r.Finds + r.Misses) > 0 ? "  ·  찾음 " + r.Finds.ToString("N0") + "번 / 못 찾음 " + r.Misses.ToString("N0") + "번" : ""));
            lines.Add("결과: " + RunLog.ResName(r.Res) + (string.IsNullOrEmpty(r.Detail) ? "" : " — " + r.Detail));
            detail.Text = string.Join("\r\n", lines);
            detail.ForeColor = Th.Text;
            string f = RunLog.ShotPath(r);
            bool has = f.Length > 0 && File.Exists(f);
            openShot.Visible = has; pic.Visible = has;
            if (has)
                try { using (var fs = new FileStream(f, FileMode.Open, FileAccess.Read, FileShare.ReadWrite)) pic.Image = new Bitmap(Image.FromStream(fs)); } catch { }
        }

        void OpenShot()
        {
            var r = Cur; if (r == null) return;
            string f = RunLog.ShotPath(r);
            if (f.Length > 0 && File.Exists(f)) try { Process.Start(f); } catch { }
        }
    }
}
