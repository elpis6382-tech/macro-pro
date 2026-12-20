using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Windows.Forms;

namespace KeyMacroPro
{
    public class SetFile { public string Kind = "keymacro-targets"; public List<TSet> Sets = new List<TSet>(); }

    // 「막대」 탭: 도구 막대 · 과녁 · 실행 방법 · 막대 모양 · 저장한 과녁
    class BarPage
    {
        readonly MainForm f; readonly Store st; readonly Engine eng; readonly Floating fl;
        Settings S { get { return st.Settings; } }
        DataGridView tGrid, sGrid;
        Btn openBtn, runBtn;
        Label state;
        bool loading;

        public BarPage(MainForm f, Store st, Engine eng, Floating fl) { this.f = f; this.st = st; this.eng = eng; this.fl = fl; }

        static TableLayoutPanel Form2()
        {
            var t = new TableLayoutPanel { ColumnCount = 2, AutoSize = true, AutoSizeMode = AutoSizeMode.GrowAndShrink, Dock = DockStyle.Top, BackColor = Color.Transparent };
            t.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, Th.P(118)));
            t.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
            return t;
        }
        static void Row(TableLayoutPanel t, string label, params Control[] cs)
        {
            var l = Th.L(label, Th.F, Th.Sub); l.Margin = new Padding(0, Th.P(9), Th.P(4), 0);
            var fl = new Flow().Add(cs);
            t.RowCount++;
            t.Controls.Add(l, 0, t.RowCount - 1);
            t.Controls.Add(fl, 1, t.RowCount - 1);
        }
        static Label Tip(string s, int w = 430) { var l = Th.L(s, Th.FS, Th.Sub); l.MaximumSize = new Size(Th.P(w), 0); return l; }

        public void Build(Control page)
        {
            var wrap = new FlowLayoutPanel { Dock = DockStyle.Fill, AutoScroll = true, BackColor = Th.Bg, FlowDirection = FlowDirection.LeftToRight };
            page.Controls.Add(wrap);
            Func<string, int, int, Card> mk = (title, w, h) => new Card(title) { Width = Th.P(w), Height = Th.P(h), Margin = new Padding(0, 0, Th.P(12), Th.P(12)) };

            // --- 도구 막대 ---
            var c1 = mk("도구 막대", 470, 290);
            var t1 = Form2();
            openBtn = new Btn("", Th.Accent, 150) { Height = Th.P(40) };
            openBtn.Click += (s, e) => { if (fl.Shown) fl.CloseBar(); else fl.ShowBar(); Refresh(); };
            runBtn = new Btn("", Th.Panel2, 150) { Height = Th.P(40) };
            runBtn.Click += (s, e) => { fl.ToggleRun(); Refresh(); };
            Row(t1, "", openBtn, runBtn);
            state = Th.L("", Th.FB, Th.Text);
            Row(t1, "상태", state);
            var key = new KeyBox(S.BarVk, 150) { AllowMods = false };
            key.Changed += (s, e) => { if (key.Vk != 0) { S.BarVk = key.Vk; f.MarkDirty(); Refresh(); } };
            Row(t1, "시작/정지 키", key);
            Row(t1, "", Tip("화면에 뜬 막대에서 ◉로 과녁을 놓고 끌어서 위치를 정한 다음 ▶ 또는 시작/정지 키를 누르세요. 과녁을 두 번 클릭하면 설정, 오른쪽 클릭하면 메뉴가 나와요.", 310));
            c1.Controls.Add(t1);

            // --- 지금 과녁 ---
            var c2 = mk("지금 과녁", 470, 410);
            tGrid = new DataGridView { Dock = DockStyle.Fill };
            Th.StyleGrid(tGrid);
            tGrid.MultiSelect = false;
            tGrid.Columns.Add("n", "번호"); tGrid.Columns.Add("k", "동작"); tGrid.Columns.Add("p", "위치"); tGrid.Columns.Add("w", "다음까지");
            tGrid.Columns[0].FillWeight = 14; tGrid.Columns[1].FillWeight = 40; tGrid.Columns[2].FillWeight = 34; tGrid.Columns[3].FillWeight = 22;
            foreach (DataGridViewColumn c in tGrid.Columns) c.SortMode = DataGridViewColumnSortMode.NotSortable;
            tGrid.CellDoubleClick += (s, e) => { if (e.RowIndex >= 0) { fl.EditTarget(e.RowIndex); Refresh(); } };
            var tb = new Flow { Dock = DockStyle.Bottom };
            var addC = new Btn("+ 클릭", Th.Panel2); addC.Click += (s, e) => { fl.Add(0, 0, 0); Refresh(); };
            var addS = new Btn("+ 스와이프", Th.Panel2); addS.Click += (s, e) => { fl.Add(1, 0, 0); Refresh(); };
            var ed = new Btn("설정", Th.Panel2); ed.Click += (s, e) => { int i = SelT(); if (i >= 0) { fl.EditTarget(i); Refresh(); } };
            var up = new Btn("↑", Th.Panel2); up.Click += (s, e) => MoveT(-1);
            var dn = new Btn("↓", Th.Panel2); dn.Click += (s, e) => MoveT(1);
            var del = new Btn("지우기", Th.Panel2); del.Click += (s, e) => { int i = SelT(); if (i >= 0) { st.Cur.RemoveAt(i); Changed(); } };
            var clr = new Btn("모두 지우기", Th.Panel2);
            clr.Click += (s, e) => { if (st.Cur.Count > 0 && Ask.Yes("모두 지우기", "지금 과녁 " + st.Cur.Count + "개를 모두 지울까요?\n저장한 과녁은 그대로 남아요.", "모두 지우기")) { st.Cur.Clear(); st.CurName = ""; Changed(); } };
            tb.Add(addC, addS, ed, up, dn, del, clr);
            c2.Controls.Add(tGrid); c2.Controls.Add(tb);

            // --- 실행 ---
            var c3 = mk("실행 방법", 470, 410);
            var t3 = Form2();
            var iv = new NumBox(S.TInterval, 1, 3600000, 10, 130); iv.Changed += (s, e) => { S.TInterval = iv.Value; f.MarkDirty(); };
            Row(t3, "기본 간격", iv, Th.L("ms (과녁 사이)", Th.FS, Th.Sub));
            var rd = new NumBox(S.TRand, 0, 60000, 10, 130); rd.Changed += (s, e) => { S.TRand = rd.Value; f.MarkDirty(); };
            Row(t3, "랜덤 추가", rd, Th.L("ms (사람처럼 들쭉날쭉)", Th.FS, Th.Sub));
            var jt = new NumBox(S.TJitter, 0, 200, 1, 130); jt.Changed += (s, e) => { S.TJitter = jt.Value; f.MarkDirty(); };
            Row(t3, "위치 흔들기", jt, Th.L("px (매번 조금씩 다른 곳)", Th.FS, Th.Sub));
            var sm = Th.Combo(new[] { "끌 때까지", "횟수만큼", "시간만큼" }, S.TStopMode, 110);
            var rp = new NumBox(S.TRepeat, 1, 10000000, 1, 110); var sc = new NumBox(S.TSec, 1, 864000, 10, 110);
            var rpl = Th.L("바퀴", Th.FS, Th.Sub); var scl = Th.L("초", Th.FS, Th.Sub);
            Action smv = () => { rp.Visible = rpl.Visible = S.TStopMode == 1; sc.Visible = scl.Visible = S.TStopMode == 2; };
            sm.SelectedIndexChanged += (s, e) => { S.TStopMode = sm.SelectedIndex; smv(); f.MarkDirty(); };
            rp.Changed += (s, e) => { S.TRepeat = rp.Value; f.MarkDirty(); };
            sc.Changed += (s, e) => { S.TSec = sc.Value; f.MarkDirty(); };
            smv();
            Row(t3, "멈출 때", sm, rp, rpl, sc, scl);
            var ld = new NumBox(S.TLoopDelay, 0, 3600000, 50, 130); ld.Changed += (s, e) => { S.TLoopDelay = ld.Value; f.MarkDirty(); };
            Row(t3, "바퀴 사이 대기", ld, Th.L("ms", Th.FS, Th.Sub));
            var sd = new NumBox(S.TStartDelay, 0, 600000, 100, 130); sd.Changed += (s, e) => { S.TStartDelay = sd.Value; f.MarkDirty(); };
            Row(t3, "시작 전 대기", sd, Th.L("ms", Th.FS, Th.Sub));
            var rm = new Switch(S.TReturnMouse); rm.Changed += (s, e) => { S.TReturnMouse = rm.On; f.MarkDirty(); };
            Row(t3, "끝나면 마우스", rm, Th.L("원래 자리로", Th.FS, Th.Sub));
            var rw = new Switch(S.TRecWait); rw.Changed += (s, e) => { S.TRecWait = rw.On; f.MarkDirty(); };
            Row(t3, "녹화한 간격", rw, Th.L("켜면 녹화 때 쉰 시간 그대로, 끄면 기본 간격", Th.FS, Th.Sub));
            c3.Controls.Add(t3);

            // --- 막대 모양 ---
            var c4 = mk("막대 모양", 470, 290);
            var t4 = Form2();
            var lay = Th.Combo(new[] { "세로", "가로" }, S.BarLayout, 110);
            lay.SelectedIndexChanged += (s, e) => { if (loading) return; S.BarLayout = lay.SelectedIndex; f.MarkDirty(); fl.Restyle(); };
            Row(t4, "방향", lay);
            var lv = Th.Combo(new[] { "전체", "주요 기능", "시작만" }, S.BarLevel, 110);
            lv.SelectedIndexChanged += (s, e) => { if (loading) return; S.BarLevel = lv.SelectedIndex; fl.Bar.Level = S.BarLevel; f.MarkDirty(); fl.Restyle(); };
            Row(t4, "처음 열 때", lv);
            var lk = Th.Combo(new[] { "테두리", "반투명" }, S.BarLook, 110);
            lk.SelectedIndexChanged += (s, e) => { if (loading) return; S.BarLook = lk.SelectedIndex; f.MarkDirty(); fl.Restyle(); };
            Row(t4, "스타일", lk);
            var bs = new NumBox(S.BarSize, 28, 72, 2, 120); bs.Changed += (s, e) => { S.BarSize = bs.Value; f.MarkDirty(); fl.Restyle(); };
            Row(t4, "버튼 크기", bs, Th.L("px", Th.FS, Th.Sub));
            var ts = new NumBox(S.TargetSize, 18, 90, 2, 120); ts.Changed += (s, e) => { S.TargetSize = ts.Value; f.MarkDirty(); fl.Restyle(); };
            Row(t4, "과녁 크기", ts, Th.L("px", Th.FS, Th.Sub));
            Row(t4, "", Tip("⌄(가로는 ‹)를 누를 때마다 전체 → 주요 기능 → 시작만으로 접혀요. ▶를 길게 누르거나 오른쪽 클릭하면 다시 펼쳐져요. 막대는 화면 밖으로 안 나가요.", 310));
            c4.Controls.Add(t4);

            // --- 저장한 과녁 ---
            var c5 = mk("저장한 과녁", 952, 300);
            sGrid = new DataGridView { Dock = DockStyle.Fill };
            Th.StyleGrid(sGrid);
            sGrid.MultiSelect = false;
            sGrid.Columns.Add("n", "이름"); sGrid.Columns.Add("c", "과녁"); sGrid.Columns.Add("t", "저장한 때");
            sGrid.Columns[0].FillWeight = 55; sGrid.Columns[1].FillWeight = 15; sGrid.Columns[2].FillWeight = 30;
            foreach (DataGridViewColumn c in sGrid.Columns) c.SortMode = DataGridViewColumnSortMode.NotSortable;
            sGrid.CellDoubleClick += (s, e) => { var set = SelS(); if (set != null) { fl.Load(set); Refresh(); } };
            var sb = new Flow { Dock = DockStyle.Bottom };
            var ld2 = new Btn("불러오기", Th.Accent); ld2.Click += (s, e) => { var set = SelS(); if (set != null) { fl.Load(set); Refresh(); } };
            var sv = new Btn("지금 과녁 저장", Th.Panel2); sv.Click += (s, e) => { fl.SaveSet(); Refresh(); };
            var rn = new Btn("이름 바꾸기", Th.Panel2);
            rn.Click += (s, e) =>
            {
                var set = SelS(); if (set == null) return;
                var n = Ask.Text("이름 바꾸기", "새 이름", set.Name);
                if (n == null || n.Trim().Length == 0) return;
                n = n.Trim();
                if (st.Sets.Exists(x => x != set && x.Name == n)) { f.ShowNote("같은 이름이 이미 있어요"); return; }
                if (st.CurName == set.Name) st.CurName = n;
                set.Name = n; Changed();
            };
            var dl = new Btn("지우기", Th.Panel2);
            dl.Click += (s, e) => { var set = SelS(); if (set != null && Ask.Yes("지우기", "「" + set.Name + "」을(를) 지울까요?", "지우기")) { st.Sets.Remove(set); Changed(); } };
            var ex = new Btn("내보내기", Th.Panel2); ex.Click += (s, e) => Export(false);
            var ea = new Btn("전부 내보내기", Th.Panel2); ea.Click += (s, e) => Export(true);
            var im = new Btn("파일에서 가져오기", Th.Panel2); im.Click += (s, e) => Import();
            sb.Add(ld2, sv, rn, dl, ex, ea, im);
            c5.Controls.Add(sGrid); c5.Controls.Add(sb);

            wrap.Controls.AddRange(new Control[] { c1, c4, c2, c3, c5 });
            Refresh();
        }

        int SelT() { return tGrid.SelectedRows.Count > 0 ? tGrid.SelectedRows[0].Index : -1; }
        TSet SelS() { return sGrid.SelectedRows.Count > 0 ? sGrid.SelectedRows[0].Tag as TSet : null; }

        void MoveT(int d)
        {
            int i = SelT(), j = i + d;
            if (i < 0 || j < 0 || j >= st.Cur.Count) return;
            var t = st.Cur[i]; st.Cur.RemoveAt(i); st.Cur.Insert(j, t);
            Changed();
            if (j < tGrid.Rows.Count) { tGrid.ClearSelection(); tGrid.Rows[j].Selected = true; }
        }

        void Changed() { f.MarkDirty(); fl.Reload(); Refresh(); }

        public void Refresh()
        {
            if (tGrid == null) return;
            loading = true;
            openBtn.Text = fl.Shown ? "도구 막대 닫기" : "도구 막대 열기";
            openBtn.SetColor(fl.Shown ? Th.Panel2 : Th.Accent);
            bool on = eng.Targets.On;
            runBtn.Text = (on ? "■ 정지" : "▶ 과녁 시작") + " (" + KeyName.Base(S.BarVk) + ")";
            runBtn.SetColor(on ? Th.Accent : Th.Panel2);
            state.Text = fl.Recording ? "● 녹화 중" : on ? eng.Targets.Status() : "과녁 " + st.Cur.Count + "개" + (st.CurName.Length > 0 ? "  ·  " + st.CurName : "");
            int sel = SelT();
            tGrid.Rows.Clear();
            for (int i = 0; i < st.Cur.Count; i++)
            {
                var t = st.Cur[i];
                string pos = t.Kind == 1 ? t.X + "," + t.Y + " → " + t.X2 + "," + t.Y2 : t.X + ", " + t.Y;
                int r = tGrid.Rows.Add((i + 1).ToString(), (t.Off ? "(건너뜀) " : "") + t.Desc(), pos, t.Wait > 0 ? t.Wait + "ms" : "기본");
                tGrid.Rows[r].Tag = t;
            }
            if (sel >= 0 && sel < tGrid.Rows.Count) { tGrid.ClearSelection(); tGrid.Rows[sel].Selected = true; }
            var ss = SelS();
            sGrid.Rows.Clear();
            foreach (var set in st.Sets)
            {
                int r = sGrid.Rows.Add((set.Name == st.CurName ? "✔ " : "") + set.Name, set.Tgts.Count + "개", set.Saved ?? "");
                sGrid.Rows[r].Tag = set;
                if (set == ss) { sGrid.ClearSelection(); sGrid.Rows[r].Selected = true; }
            }
            loading = false;
        }

        void Export(bool all)
        {
            var one = SelS();
            if (!all && one == null) { f.ShowNote("내보낼 과녁을 목록에서 고르세요"); return; }
            if (all && st.Sets.Count == 0) { f.ShowNote("내보낼 저장 과녁이 없어요"); return; }
            var list = all ? st.Sets : new List<TSet> { one };
            using (var d = new SaveFileDialog { Filter = "키 매크로 과녁 파일|*.kmt|모든 파일|*.*", FileName = all ? "과녁_백업.kmt" : San(one.Name) + ".kmt" })
            {
                if (d.ShowDialog(f) != DialogResult.OK) return;
                File.WriteAllText(d.FileName, Store.ToJson(new SetFile { Sets = list }), System.Text.Encoding.UTF8);
                f.ShowNote("저장했어요: " + d.FileName);
            }
        }
        static string San(string s) { foreach (var c in Path.GetInvalidFileNameChars()) s = s.Replace(c, '_'); return s; }

        void Import()
        {
            using (var d = new OpenFileDialog { Filter = "키 매크로 과녁 파일|*.kmt;*.json|모든 파일|*.*" })
            {
                if (d.ShowDialog(f) != DialogResult.OK) return;
                SetFile sf = null;
                try { sf = new System.Web.Script.Serialization.JavaScriptSerializer { MaxJsonLength = int.MaxValue }.Deserialize<SetFile>(File.ReadAllText(d.FileName, System.Text.Encoding.UTF8)); } catch { }
                if (sf == null || sf.Sets == null || sf.Sets.Count == 0) { f.ShowNote("가져올 과녁이 없어요 (파일 형식 확인)"); return; }
                foreach (var set in sf.Sets)
                {
                    if (set.Tgts == null) set.Tgts = new List<Tgt>();
                    string n = string.IsNullOrEmpty(set.Name) ? "가져온 과녁" : set.Name, b = n; int k = 2;
                    while (st.Sets.Exists(x => x.Name == n)) n = b + " (" + (k++) + ")";
                    set.Name = n;
                    st.Sets.Add(set);
                }
                Changed();
                f.ShowNote(sf.Sets.Count + "개 과녁 설정을 가져왔어요");
            }
        }
    }
}
