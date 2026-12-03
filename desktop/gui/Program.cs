using System;
using System.Collections.Concurrent;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Forms;

internal sealed class NexaLinkWindow : Form
{
    private static readonly Color Background = Color.FromArgb(16, 14, 23);
    private static readonly Color Panel = Color.FromArgb(27, 23, 38);
    private static readonly Color Foreground = Color.FromArgb(245, 240, 252);
    private static readonly Color Muted = Color.FromArgb(194, 184, 210);
    private static readonly Color Accent = Color.FromArgb(216, 201, 255);
    private static readonly string[] Commands = {
        "webrtc", "chat", "file", "send", "location", "assist", "control"
    };

    private readonly ComboBox mode = new ComboBox();
    private readonly ComboBox role = new ComboBox();
    private readonly TextBox address = new TextBox();
    private readonly RichTextBox transcript = new RichTextBox();
    private readonly Label prompt = new Label();
    private readonly TextBox response = new TextBox();
    private readonly Button submit = MakeButton("Continue", true);
    private readonly Button start = MakeButton("Start session", true);
    private readonly Button copyInvite = MakeButton("Copy invite", false);
    private readonly Button stop = MakeButton("Stop", false);
    private readonly Button browse = MakeButton("Browse…", false);
    private readonly Label status = new Label();
    private readonly System.Windows.Forms.Timer timer = new System.Windows.Forms.Timer();
    private ConcurrentQueue<Line> output = new ConcurrentQueue<Line>();
    private Process process;
    private SessionJob job;
    private bool waiting;
    private string confirmation;
    private string inviteCode;
    private bool stdoutEnded;
    private bool stderrEnded;

    [STAThread]
    private static void Main(string[] args)
    {
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        using (var window = new NexaLinkWindow())
        {
            if (args.Length == 1 && args[0] == "--smoke-test")
            {
                Uri configured;
                if (window.Handle == IntPtr.Zero || window.mode.Items.Count != Commands.Length ||
                    window.start.Enabled != TrySignalingAddress(window.address.Text, out configured) ||
                    window.submit.Enabled || window.stop.Enabled)
                    throw new InvalidOperationException("The initial desktop window is invalid.");
                return;
            }
            Application.Run(window);
        }
    }

    private NexaLinkWindow()
    {
        Text = "NexaLink";
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(880, 680);
        MinimumSize = new Size(620, 560);
        AutoScaleMode = AutoScaleMode.Dpi;
        BackColor = Background;
        ForeColor = Foreground;
        Font = new Font("Segoe UI", 10);

        var layout = new TableLayoutPanel {
            Dock = DockStyle.Fill, Padding = new Padding(22), ColumnCount = 1, RowCount = 5
        };
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 76));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 112));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 96));
        layout.RowStyles.Add(new RowStyle(SizeType.Absolute, 35));
        Controls.Add(layout);

        var heading = new Label {
            Text = "NexaLink", Font = new Font(Font.FontFamily, 24, FontStyle.Bold),
            ForeColor = Accent, Dock = DockStyle.Top, Height = 48
        };
        var header = new Panel { Dock = DockStyle.Fill };
        header.Controls.Add(new Label {
            Text = "Connect to a verified Android device", ForeColor = Muted,
            Dock = DockStyle.Bottom, Height = 26
        });
        header.Controls.Add(heading);
        layout.Controls.Add(header);

        mode.Items.AddRange(new object[] {
            "Connection check", "Encrypted chat", "Receive file from Android", "Send file to Android",
            "Receive approximate location", "Share Windows screen", "Share screen with remote input"
        });
        role.Items.AddRange(new object[] { "Quick invite", "Create room", "Join room" });
        InitializeChoice(mode);
        InitializeChoice(role);
        StyleField(address);
        address.AccessibleName = "HTTPS signaling URL";
        address.Text = Environment.GetEnvironmentVariable("NEXALINK_SIGNALING_URL") ?? "";
        if (address.Text.Length == 0)
        {
            string config = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "signaling-url.txt");
            try
            {
                var file = new FileInfo(config);
                if (file.Exists && file.Length <= 512) address.Text = File.ReadAllText(config).Trim();
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
        var setup = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 4, RowCount = 2 };
        setup.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 36));
        setup.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 17));
        setup.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 47));
        setup.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 118));
        setup.RowStyles.Add(new RowStyle(SizeType.Absolute, 24));
        setup.RowStyles.Add(new RowStyle(SizeType.Absolute, 42));
        setup.Controls.Add(LabelFor("Session"), 0, 0);
        setup.Controls.Add(LabelFor("Room"), 1, 0);
        setup.Controls.Add(LabelFor("HTTPS signaling URL"), 2, 0);
        setup.Controls.Add(mode, 0, 1);
        setup.Controls.Add(role, 1, 1);
        setup.Controls.Add(address, 2, 1);
        setup.Controls.Add(start, 3, 1);
        layout.Controls.Add(setup);

        transcript.Dock = DockStyle.Fill;
        transcript.ReadOnly = true;
        transcript.BackColor = Panel;
        transcript.ForeColor = Foreground;
        transcript.BorderStyle = BorderStyle.None;
        transcript.DetectUrls = false;
        transcript.AccessibleName = "Session activity";
        layout.Controls.Add(transcript);

        var composer = new TableLayoutPanel {
            Dock = DockStyle.Fill, Padding = new Padding(0, 8, 0, 0), ColumnCount = 4, RowCount = 2
        };
        composer.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        composer.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 88));
        composer.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 105));
        composer.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 66));
        composer.RowStyles.Add(new RowStyle(SizeType.Percent, 52));
        composer.RowStyles.Add(new RowStyle(SizeType.Percent, 48));
        prompt.Text = "Choose a session to begin.";
        prompt.ForeColor = Muted;
        prompt.Dock = DockStyle.Fill;
        composer.Controls.Add(prompt, 0, 0);
        composer.SetColumnSpan(prompt, 4);
        StyleField(response);
        response.AccessibleName = "Current step response";
        response.MaxLength = 8192;
        composer.Controls.Add(response, 0, 1);
        composer.Controls.Add(browse, 1, 1);
        composer.Controls.Add(submit, 2, 1);
        composer.Controls.Add(stop, 3, 1);
        layout.Controls.Add(composer);

        status.Text = "Ready";
        address.TextChanged += (sender, args) => UpdateSetupStatus();
        status.ForeColor = Muted;
        status.Dock = DockStyle.Fill;
        var footer = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 1 };
        footer.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        footer.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 112));
        footer.Controls.Add(status, 0, 0);
        footer.Controls.Add(copyInvite, 1, 0);
        layout.Controls.Add(footer);
        copyInvite.Enabled = false;
        copyInvite.Click += (sender, args) => {
            if (inviteCode == null) return;
            try { Clipboard.SetText(inviteCode); status.Text = "Private invite copied."; }
            catch (ExternalException) { status.Text = "Clipboard is busy. Select the code in session activity."; }
        };

        start.Click += (sender, args) => StartSession();
        stop.Click += (sender, args) => Finish("Session stopped.");
        submit.Click += (sender, args) => Respond();
        browse.Click += (sender, args) => BrowseForPath();
        response.KeyDown += (sender, args) => {
            if (args.KeyCode == Keys.Enter) {
                args.SuppressKeyPress = true;
                Respond();
            }
        };
        FormClosing += (sender, args) => Finish("");
        timer.Interval = 80;
        timer.Tick += (sender, args) => DrainOutput();
        SetWaiting(false);
        stop.Enabled = false;
        UpdateSetupStatus();
    }

    private static Label LabelFor(string text)
    {
        return new Label { Text = text, Dock = DockStyle.Fill, ForeColor = Muted, AutoEllipsis = true };
    }

    private static Button MakeButton(string title, bool primary)
    {
        var button = new Button {
            Text = title, Dock = DockStyle.Fill, FlatStyle = FlatStyle.Flat,
            BackColor = primary ? Accent : Panel, ForeColor = primary ? Background : Foreground
        };
        button.FlatAppearance.BorderSize = 0;
        return button;
    }

    private static void StyleField(TextBox field)
    {
        field.Dock = DockStyle.Fill;
        field.BackColor = Panel;
        field.ForeColor = Foreground;
        field.BorderStyle = BorderStyle.FixedSingle;
    }

    private static void InitializeChoice(ComboBox choice)
    {
        choice.Dock = DockStyle.Fill;
        choice.DropDownStyle = ComboBoxStyle.DropDownList;
        choice.BackColor = Panel;
        choice.ForeColor = Foreground;
        choice.SelectedIndex = 0;
    }

    private static bool TrySignalingAddress(string input, out Uri uri)
    {
        string url = input.Trim();
        uri = null;
        return url.Length <= 512 && url.StartsWith("https://", StringComparison.Ordinal) &&
            Uri.TryCreate(url, UriKind.Absolute, out uri) &&
            !string.IsNullOrEmpty(uri.Host) && uri.UserInfo.Length == 0 &&
            uri.Fragment.Length == 0 && uri.Query.Length == 0;
    }

    private void UpdateSetupStatus()
    {
        if (process != null) return;
        Uri uri;
        start.Enabled = TrySignalingAddress(address.Text, out uri);
        status.Text = start.Enabled ? "Ready" :
            string.IsNullOrWhiteSpace(address.Text)
                ? "Signaling service required. Use a configured NexaLink package or enter your HTTPS server."
                : "Enter a valid HTTPS signaling URL.";
    }

    private void StartSession()
    {
        Uri uri;
        if (!TrySignalingAddress(address.Text, out uri))
        {
            UpdateSetupStatus();
            address.Focus();
            return;
        }
        string basePath = AppDomain.CurrentDomain.BaseDirectory;
        string agent = Path.Combine(basePath, "nexalink-windows-agent.exe");
        if (!File.Exists(agent) || !File.Exists(Path.Combine(basePath, "nexalink-rtcbridge.exe")))
        {
            status.Text = "Extract the complete Windows package into one folder.";
            return;
        }
        if (process != null) return;

        transcript.Clear();
        status.Text = "Starting session…";
        prompt.Text = "Waiting for pairing instructions…";
        try
        {
            var sessionOutput = output = new ConcurrentQueue<Line>();
            stdoutEnded = stderrEnded = false;
            job = new SessionJob();
            string suffix = new[] { "-invite", "-create", "-join" }[role.SelectedIndex];
            string action = Commands[mode.SelectedIndex] + suffix;
            process = new Process { StartInfo = new ProcessStartInfo {
                FileName = agent,
                // AbsoluteUri escapes embedded spaces and quotes. The command is selected locally.
                Arguments = action + " \"" + uri.AbsoluteUri.Replace("\"", "%22") + "\"",
                WorkingDirectory = basePath,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardInput = true,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                StandardOutputEncoding = Encoding.UTF8,
                StandardErrorEncoding = Encoding.UTF8
            }};
            process.StartInfo.EnvironmentVariables["NEXALINK_GUI"] = "1";
            process.OutputDataReceived += (sender, args) => sessionOutput.Enqueue(new Line(args.Data, false));
            process.ErrorDataReceived += (sender, args) => sessionOutput.Enqueue(new Line(args.Data, true));
            if (!process.Start()) throw new InvalidOperationException("Agent did not start.");
            job.Assign(process);
            process.BeginOutputReadLine();
            process.BeginErrorReadLine();
            mode.Enabled = role.Enabled = address.Enabled = start.Enabled = false;
            stop.Enabled = true;
            timer.Start();
        }
        catch (Exception error)
        {
            Finish("Could not start the Windows companion.");
            Append(error.Message);
        }
    }

    private void DrainOutput()
    {
        Line line;
        // Leave paint and input responsive even when the child writes a burst.
        for (int index = 0; index < 100 && output.TryDequeue(out line); index++)
        {
            if (line.Text == null)
            {
                if (line.Error) stderrEnded = true;
                else stdoutEnded = true;
                continue;
            }
            const string promptMarker = "NEXALINK_PROMPT\t";
            const string confirmMarker = "NEXALINK_CONFIRM\t";
            if (!line.Error && line.Text.StartsWith(promptMarker, StringComparison.Ordinal))
            {
                confirmation = null;
                submit.Text = "Continue";
                prompt.Text = line.Text.Substring(promptMarker.Length);
                SetWaiting(true);
            }
            else if (!line.Error && line.Text.StartsWith(confirmMarker, StringComparison.Ordinal))
            {
                string[] fields = line.Text.Substring(confirmMarker.Length).Split(new[] { '\t' }, 3);
                if (fields.Length != 3) continue;
                confirmation = fields[0];
                submit.Text = fields[1];
                prompt.Text = fields[2];
                SetWaiting(true);
            }
            else
            {
                Append(line.Text);
                if (!line.Error && line.Text.StartsWith("Invite code: nexalink:invite:1:", StringComparison.Ordinal))
                {
                    inviteCode = line.Text.Substring("Invite code: ".Length);
                    copyInvite.Enabled = true;
                    status.Text = "Invite ready. Share it privately.";
                }
            }
        }
        if (process != null && process.HasExited)
        {
            if (job != null) { job.Dispose(); job = null; }
            if (stdoutEnded && stderrEnded && output.IsEmpty)
                Finish(process.ExitCode == 0 ? "Session ended." : "Session failed. See activity above.");
        }
    }

    private void Append(string text)
    {
        if (transcript.TextLength > 50000)
        {
            transcript.Select(0, 15000);
            transcript.SelectedText = "";
        }
        transcript.AppendText(text + Environment.NewLine);
        transcript.SelectionStart = transcript.TextLength;
        transcript.ScrollToCaret();
    }

    private void SetWaiting(bool enabled)
    {
        waiting = enabled;
        response.Enabled = enabled && confirmation == null;
        submit.Enabled = enabled;
        browse.Enabled = response.Enabled &&
            (prompt.Text.StartsWith("Path of the file", StringComparison.Ordinal) ||
             prompt.Text.StartsWith("Save the received file", StringComparison.Ordinal));
        if (response.Enabled) response.Focus();
    }

    private void Respond()
    {
        if (!waiting || process == null) return;
        string value = confirmation ?? response.Text;
        if (string.IsNullOrWhiteSpace(value) || value.IndexOfAny(new[] { '\r', '\n' }) >= 0) return;
        try
        {
            var input = process.StandardInput.BaseStream;
            byte[] bytes = Encoding.UTF8.GetBytes(value + "\n");
            input.Write(bytes, 0, bytes.Length);
            input.Flush();
            confirmation = null;
            submit.Text = "Continue";
            response.Clear();
            prompt.Text = "Waiting for the paired device…";
            SetWaiting(false);
        }
        catch (IOException) { Finish("The session has closed."); }
        catch (InvalidOperationException) { Finish("The session has closed."); }
    }

    private void BrowseForPath()
    {
        bool saving = prompt.Text.StartsWith("Save the received file", StringComparison.Ordinal);
        using (FileDialog dialog = saving ? (FileDialog)new SaveFileDialog() : new OpenFileDialog())
        {
            if (dialog.ShowDialog(this) == DialogResult.OK) response.Text = dialog.FileName;
        }
    }

    private void Finish(string message)
    {
        timer.Stop();
        copyInvite.Enabled = false;
        inviteCode = null;
        if (process != null)
        {
            try { if (!process.HasExited) process.Kill(); }
            catch (InvalidOperationException) { }
            catch (System.ComponentModel.Win32Exception) { }
            process.Dispose();
            process = null;
        }
        if (job != null) { job.Dispose(); job = null; }
        response.Clear();
        confirmation = null;
        submit.Text = "Continue";
        SetWaiting(false);
        mode.Enabled = role.Enabled = address.Enabled = true;
        Uri configured;
        start.Enabled = TrySignalingAddress(address.Text, out configured);
        stop.Enabled = false;
        prompt.Text = "Choose a session to begin.";
        status.Text = message;
    }

    private sealed class Line
    {
        public readonly string Text;
        public readonly bool Error;
        public Line(string text, bool error) { Text = text; Error = error; }
    }
}

internal sealed class SessionJob : IDisposable
{
    private IntPtr handle;

    public SessionJob()
    {
        handle = CreateJobObject(IntPtr.Zero, null);
        if (handle == IntPtr.Zero) throw new System.ComponentModel.Win32Exception();
        var info = new ExtendedLimit();
        info.Basic.LimitFlags = 0x2000; // JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
        if (!SetInformationJobObject(handle, 9, ref info, (uint)Marshal.SizeOf(typeof(ExtendedLimit))))
        {
            var error = new System.ComponentModel.Win32Exception();
            Dispose();
            throw error;
        }
    }

    public void Assign(Process process)
    {
        if (!AssignProcessToJobObject(handle, process.Handle)) throw new System.ComponentModel.Win32Exception();
    }

    public void Dispose()
    {
        if (handle == IntPtr.Zero) return;
        CloseHandle(handle);
        handle = IntPtr.Zero;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct BasicLimit
    {
        public long ProcessTime, JobTime;
        public uint LimitFlags;
        public UIntPtr MinWorkingSet, MaxWorkingSet;
        public uint ActiveProcesses;
        public UIntPtr Affinity;
        public uint PriorityClass, SchedulingClass;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct IoCounters
    {
        public ulong ReadOperations, WriteOperations, OtherOperations;
        public ulong ReadBytes, WriteBytes, OtherBytes;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct ExtendedLimit
    {
        public BasicLimit Basic;
        public IoCounters Io;
        public UIntPtr ProcessMemory, JobMemory, PeakProcessMemory, PeakJobMemory;
    }

    [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern IntPtr CreateJobObject(IntPtr attributes, string name);
    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool SetInformationJobObject(IntPtr job, int infoClass, ref ExtendedLimit info, uint length);
    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);
    [DllImport("kernel32.dll")]
    private static extern bool CloseHandle(IntPtr handle);
}
