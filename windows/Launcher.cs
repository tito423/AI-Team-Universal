// "AI Team.exe": named tray launcher for the dashboard (owner rule: every
// background job shows a clear name and icon, and never blocks shutdown).
// Starts the bundled Python hidden, inside a job object, so closing this one
// program ends everything it started. Uses only paths next to the exe.
using System;
using System.Diagnostics;
using System.Drawing;
using System.Globalization;
using System.IO;
using System.Net;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;

[assembly: AssemblyTitle("AI Team")]
[assembly: AssemblyProduct("AI Team")]
[assembly: AssemblyDescription("AI Team dashboard")]
[assembly: AssemblyVersion(BuildInfo.Version)]
[assembly: AssemblyFileVersion(BuildInfo.Version)]

static class Launcher
{
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] static extern IntPtr CreateJobObject(IntPtr a, string name);
    [DllImport("kernel32.dll")] static extern bool SetInformationJobObject(IntPtr job, int cls, ref EXTENDED info, int len);
    [DllImport("kernel32.dll")] static extern bool AssignProcessToJobObject(IntPtr job, IntPtr proc);
    [StructLayout(LayoutKind.Sequential)] struct BASIC {
        public long PerProcessUserTimeLimit, PerJobUserTimeLimit; public uint LimitFlags;
        public UIntPtr Min, Max; public uint ActiveProcessLimit; public UIntPtr Affinity; public uint Priority, Scheduling; }
    [StructLayout(LayoutKind.Sequential)] struct IO { public ulong a, b, c, d, e, f; }
    [StructLayout(LayoutKind.Sequential)] struct EXTENDED { public BASIC Basic; public IO Io; public UIntPtr p, j, pp, pj; }

    const string SupportUrl = "https://paypal.me/Tito320";
    static string root, url, log;
    static Process server;
    static readonly object logLock = new object();

    static void Note(string text) {
        try { lock (logLock) File.AppendAllText(log, text + Environment.NewLine, new UTF8Encoding(false)); } catch { }
    }

    static bool Alive() {
        try {
            var r = (HttpWebRequest)WebRequest.Create(url + "api/recent");
            r.Proxy = null; r.Timeout = 1500;
            using (var a = (HttpWebResponse)r.GetResponse()) return a.StatusCode == HttpStatusCode.OK;
        } catch { return false; }
    }

    static void Open(string destination) {
        try { Process.Start(new ProcessStartInfo(destination) { UseShellExecute = true }); }
        catch (Exception e) { Note(e.Message); }
    }

    static ContextMenuStrip CreateTrayMenu() {
        var menu = new ContextMenuStrip();
        menu.Items.Add("Open AI Team", null, (s, e) => Open(url));
        string supportLabel = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "ar"
            ? "دعم التطبيق" : "Support the app";
        menu.Items.Add(supportLabel, null, (s, e) => Open(SupportUrl));
        menu.Items.Add("Exit", null, (s, e) => Application.Exit());
        return menu;
    }

    [STAThread]
    static int Main(string[] args) {
        bool quiet = Array.IndexOf(args, "--no-browser") >= 0;
        root = AppDomain.CurrentDomain.BaseDirectory;
        int port;
        if (!int.TryParse(Environment.GetEnvironmentVariable("AI_TEAM_PORT"), out port)) port = 8797;
        url = "http://127.0.0.1:" + port + "/";
        string team = Path.Combine(root, "team"), python = Path.Combine(root, @"python\python.exe");
        log = Path.Combine(team, @"out\dashboard.log");
        bool first;
        using (new Mutex(true, "AI-Team-Launcher-" + port, out first)) {
            if (!first || Alive()) { if (!quiet) Open(url); return 0; }
            if (!File.Exists(python) || !File.Exists(Path.Combine(team, "app.py"))) {
                MessageBox.Show("Extract the whole ZIP first, then run AI Team.exe.", "AI Team"); return 2;
            }
            Directory.CreateDirectory(Path.GetDirectoryName(log));
            try { if (File.Exists(log) && new FileInfo(log).Length > 1 << 20) File.Delete(log); } catch { }
            var psi = new ProcessStartInfo(python, "-B -X utf8 app.py") {
                WorkingDirectory = team, UseShellExecute = false, CreateNoWindow = true,
                RedirectStandardOutput = true, RedirectStandardError = true };
            psi.EnvironmentVariables["PYTHONIOENCODING"] = "utf-8";
            psi.EnvironmentVariables["PYTHONNOUSERSITE"] = "1";
            psi.EnvironmentVariables.Remove("PYTHONPATH");
            psi.EnvironmentVariables.Remove("PYTHONHOME");
            // Agent jobs run git in workspace\: never climb to a repository above this folder.
            psi.EnvironmentVariables["GIT_CEILING_DIRECTORIES"] = root.TrimEnd(Path.DirectorySeparatorChar).Replace(Path.DirectorySeparatorChar, '/');
            IntPtr job = CreateJobObject(IntPtr.Zero, null);
            var info = new EXTENDED(); info.Basic.LimitFlags = 0x2000; // kill children when this program ends
            SetInformationJobObject(job, 9, ref info, Marshal.SizeOf(typeof(EXTENDED)));
            try { server = Process.Start(psi); }
            catch (Exception e) { Note(e.Message); MessageBox.Show(e.Message, "AI Team"); return 3; }
            AssignProcessToJobObject(job, server.Handle);
            DataReceivedEventHandler h = (s, e) => { if (e.Data != null) Note(e.Data); };
            server.OutputDataReceived += h; server.ErrorDataReceived += h;
            server.BeginOutputReadLine(); server.BeginErrorReadLine();
            for (int i = 0; i < 60 && !server.HasExited && !Alive(); i++) Thread.Sleep(500);
            if (server.HasExited || !Alive()) {
                if (!server.HasExited) server.Kill();
                if (!quiet) MessageBox.Show("The dashboard did not start. See team/out/dashboard.log", "AI Team");
                return 1;
            }
            if (!quiet) Open(url);
            Application.EnableVisualStyles();
            var menu = CreateTrayMenu();
            var tray = new NotifyIcon {
                Icon = Icon.ExtractAssociatedIcon(Assembly.GetEntryAssembly().Location),
                Text = "AI Team", ContextMenuStrip = menu, Visible = true };
            tray.DoubleClick += (s, e) => Open(url);
            server.EnableRaisingEvents = true;
            server.Exited += (s, e) => Application.Exit();
            if (!server.HasExited) Application.Run();
            tray.Visible = false;
            try { if (!server.HasExited) server.Kill(); } catch { }
            return 0;
        }
    }
}
