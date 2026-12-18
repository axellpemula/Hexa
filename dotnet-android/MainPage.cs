using System.IO.Compression;
using System.Text.Json;
using Il2CppDumper;
using Microsoft.Maui.ApplicationModel.DataTransfer;
using Microsoft.Maui.Storage;

namespace Il2CppDumper.Mobile;

public sealed class MainPage : ContentPage
{
    private readonly Label _binaryLabel = new() { Text = "Executable: not selected" };
    private readonly Label _metadataLabel = new() { Text = "Metadata: not selected" };
    private readonly Label _status = new() { Text = "Choose an APK or a raw file pair." };
    private readonly Editor _log = new() { IsReadOnly = true, AutoSize = EditorAutoSizeOption.TextChanges, HeightRequest = 180 };
    private readonly VerticalStackLayout _historyList = new() { Spacing = 8 };
    private readonly Entry _forceVersion = EntryField("24.3");
    private readonly Entry _dumpAddress = EntryField("0x0");
    private readonly Entry _codeRegistration = EntryField("0x0");
    private readonly Entry _metadataRegistration = EntryField("0x0");
    private readonly Entry _fatIndex = EntryField("0");
    private readonly Switch _forceIl2CppVersion = new();
    private readonly Switch _forceDump = new();
    private readonly Switch _noRedirectedPointer = new();
    private readonly Switch _generateDummyDll = new() { IsToggled = true };
    private readonly Switch _dummyDllAddToken = new() { IsToggled = true };
    private readonly Switch _generateStruct = new() { IsToggled = true };
    private readonly Switch _dumpMethod = new() { IsToggled = true };
    private readonly Switch _dumpField = new() { IsToggled = true };
    private readonly Switch _dumpProperty = new() { IsToggled = true };
    private readonly Switch _dumpAttribute = new() { IsToggled = true };
    private readonly Switch _dumpFieldOffset = new() { IsToggled = true };
    private readonly Switch _dumpMethodOffset = new() { IsToggled = true };
    private readonly Switch _dumpTypeDefIndex = new() { IsToggled = true };
    private string? _binaryPath;
    private string? _metadataPath;
    private string? _lastOutput;
    private bool _busy;
    private CancellationTokenSource? _dumpCts;
    private Button? _cancelButton;

    public MainPage()
    {
        Title = "Hexa";
        BackgroundColor = Color.FromArgb("#F5F3EF");
        var content = new VerticalStackLayout { Padding = 18, Spacing = 12 };
        content.Children.Add(new Label { Text = "Hexa", FontSize = 28, FontAttributes = FontAttributes.Bold, TextColor = Color.FromArgb("#23231F") });
        content.Children.Add(new Label { Text = "IL2CPP metadata workbench. Use only on files you are authorized to analyze.", FontSize = 14 });
        content.Children.Add(ActionButton("Select APK / ZIP / split bundle", SelectArchiveAsync));
        content.Children.Add(ActionButton("Select libil2cpp.so + metadata", SelectRawPairAsync));
        content.Children.Add(ActionButton("Metadata Doctor / recover", MetadataDoctorAsync));
        content.Children.Add(_binaryLabel);
        content.Children.Add(_metadataLabel);
        content.Children.Add(new BoxView { HeightRequest = 1, Color = Color.FromArgb("#D5D1C8") });
        content.Children.Add(Section("DummyDll (priority feature)"));
        content.Children.Add(Toggle("Generate DummyDll", _generateDummyDll));
        content.Children.Add(Toggle("Include metadata tokens", _dummyDllAddToken));
        content.Children.Add(Toggle("Generate il2cpp.h and script.json", _generateStruct));
        content.Children.Add(Section("Dump contents"));
        content.Children.Add(Toggle("Methods", _dumpMethod));
        content.Children.Add(Toggle("Fields", _dumpField));
        content.Children.Add(Toggle("Properties", _dumpProperty));
        content.Children.Add(Toggle("Attributes", _dumpAttribute));
        content.Children.Add(Toggle("Field offsets", _dumpFieldOffset));
        content.Children.Add(Toggle("Method offsets / RVA", _dumpMethodOffset));
        content.Children.Add(Toggle("TypeDefIndex", _dumpTypeDefIndex));
        content.Children.Add(Section("Advanced"));
        content.Children.Add(Toggle("Force IL2CPP version", _forceIl2CppVersion));
        content.Children.Add(_forceVersion);
        content.Children.Add(Toggle("Treat as memory dump", _forceDump));
        content.Children.Add(new Label { Text = "Dump base address (hex)" });
        content.Children.Add(_dumpAddress);
        content.Children.Add(Toggle("No redirected pointers", _noRedirectedPointer));
        content.Children.Add(new Label { Text = "CodeRegistration (hex; 0 = auto)" });
        content.Children.Add(_codeRegistration);
        content.Children.Add(new Label { Text = "MetadataRegistration (hex; 0 = auto)" });
        content.Children.Add(_metadataRegistration);
        content.Children.Add(new Label { Text = "FAT Mach-O architecture index (zero-based)" });
        content.Children.Add(_fatIndex);
        content.Children.Add(new HorizontalStackLayout { Spacing = 10, Children = { ActionButton("Load config", LoadConfigAsync), ActionButton("Save config", SaveConfigAsync) } });
        content.Children.Add(ActionButton("Run dump", RunDumpAsync));
        _cancelButton = ActionButton("Cancel dump", CancelDump);
        _cancelButton.IsEnabled = false;
        content.Children.Add(_cancelButton);
        content.Children.Add(ActionButton("Export latest dump ZIP", ExportLatestAsync));
        content.Children.Add(Section("Dump history"));
        content.Children.Add(ActionButton("Refresh history", RefreshHistory));
        content.Children.Add(_historyList);
        content.Children.Add(_status);
        content.Children.Add(_log);
        Content = new ScrollView { Content = content };
        RefreshHistory();
    }

    private static Entry EntryField(string placeholder) => new() { Placeholder = placeholder, Keyboard = Keyboard.Text, ClearButtonVisibility = ClearButtonVisibility.WhileEditing };
    private static Label Section(string text) => new() { Text = text, FontSize = 18, FontAttributes = FontAttributes.Bold, Margin = new Thickness(0, 10, 0, 0), TextColor = Color.FromArgb("#53651F") };
    private static View Toggle(string label, Switch control) => new HorizontalStackLayout { Spacing = 12, Children = { new Label { Text = label, VerticalOptions = LayoutOptions.Center, HorizontalOptions = LayoutOptions.Fill }, control } };
    private static Button ActionButton(string title, Func<Task> action)
    {
        var button = new Button { Text = title, CornerRadius = 10, BackgroundColor = Color.FromArgb("#CFF34C"), TextColor = Color.FromArgb("#171A18") };
        button.Clicked += async (_, _) => await action();
        return button;
    }

    private async Task SelectRawPairAsync()
    {
        try
        {
            var binary = await FilePicker.Default.PickAsync(new PickOptions { PickerTitle = "Pilih libil2cpp.so" });
            if (binary is null) return;
            var metadata = await FilePicker.Default.PickAsync(new PickOptions { PickerTitle = "Pilih global-metadata.dat" });
            if (metadata is null) return;
            _binaryPath = await CopyToCacheAsync(binary, "libil2cpp.so");
            _metadataPath = await CopyToCacheAsync(metadata, "global-metadata.dat");
            UpdateSelectedLabels(binary.FileName, metadata.FileName);
        }
        catch (Exception e) { SetStatus(e.Message); }
    }

    private async Task MetadataDoctorAsync()
    {
        try
        {
            var file = await FilePicker.Default.PickAsync(new PickOptions { PickerTitle = "Pilih global-metadata.dat untuk dianalisis" });
            if (file is null) return;
            await using var source = await file.OpenReadAsync();
            using var buffer = new MemoryStream();
            await CopyBoundedAsync(source, buffer, MaxMetadataDoctorBytes);
            var diagnosis = MetadataDoctor.Diagnose(buffer.ToArray());
            var report = $"{diagnosis.Headline}\n\nUkuran: {diagnosis.FileSize:N0} byte\nMagic: {(diagnosis.MagicPresent ? "valid" : "tidak ditemukan")}\nVersi: {diagnosis.Version}\nEntropy: {diagnosis.Entropy:F2}/8\nZero bytes: {diagnosis.ZeroRatio:P1}\n\n{diagnosis.Advice}";
            if (diagnosis.RecoveryBytes is not null)
            {
                var save = await DisplayAlertAsync("Metadata Doctor", report + $"\n\nMetode: {diagnosis.RecoveryMethod}. Simpan dan gunakan salinan pulihan?", "Gunakan hasil", "Batal");
                if (!save) return;
                var recoveredPath = Path.Combine(FileSystem.CacheDirectory, "recovered-metadata-" + Guid.NewGuid().ToString("N") + ".dat");
                await File.WriteAllBytesAsync(recoveredPath, diagnosis.RecoveryBytes);
                _metadataPath = recoveredPath;
                _metadataLabel.Text = "Metadata: " + file.FileName + " (recovered copy)";
                SetStatus("Metadata pulihan disimpan sebagai salinan dan dipilih sebagai input.");
                return;
            }
            await DisplayAlertAsync("Metadata Doctor · " + diagnosis.Verdict, report, "OK");
            SetStatus(diagnosis.Headline);
        }
        catch (Exception e) { SetStatus("Metadata Doctor: " + e.Message); }
    }

    private async Task SelectArchiveAsync()
    {
        try
        {
            var picked = await FilePicker.Default.PickMultipleAsync(new PickOptions { PickerTitle = "Pilih satu APK/ZIP, atau semua APK dalam split bundle" });
            var files = picked?.ToList() ?? [];
            if (files.Count == 0) return;
            var paths = new List<string>();
            foreach (var file in files)
            {
                if (file is null) continue;
                paths.Add(await CopyToCacheAsync(file, "input-" + Path.GetFileName(file.FileName)));
            }
            var pair = await ArchiveInputResolver.ResolveManyAsync(paths, FileSystem.CacheDirectory);
            _binaryPath = pair.BinaryPath;
            _metadataPath = pair.MetadataPath;
            UpdateSelectedLabels(pair.BinaryLabel + " · " + pair.Abi, pair.MetadataLabel + " · metadata v" + pair.MetadataVersion);
            if (files.Count > 1) SetStatus($"Resolved from {files.Count} selected archives. Files ready.");
        }
        catch (Exception e) { SetStatus(e.Message); }
    }

    private const long MaxInputBytes = 1L * 1024 * 1024 * 1024;
    private const long MaxMetadataDoctorBytes = 128L * 1024 * 1024;

    private async Task<string> CopyToCacheAsync(FileResult file, string name)
    {
        var path = Path.Combine(FileSystem.CacheDirectory, Guid.NewGuid().ToString("N") + "-" + name);
        await using var input = await file.OpenReadAsync();
        await using var output = File.Create(path);
        await CopyBoundedAsync(input, output, MaxInputBytes);
        return path;
    }

    private static async Task CopyBoundedAsync(Stream input, Stream output, long limit)
    {
        var buffer = new byte[64 * 1024];
        long copied = 0;
        while (true)
        {
            var count = await input.ReadAsync(buffer);
            if (count == 0) break;
            if (count > limit - copied)
            {
                var humanLimit = limit >= 1024L * 1024 * 1024 ? $"{limit / (1024L * 1024 * 1024)} GiB" : $"{limit / (1024L * 1024)} MiB";
                throw new InvalidDataException($"Input exceeds the {humanLimit} safety limit.");
            }
            await output.WriteAsync(buffer.AsMemory(0, count));
            copied += count;
        }
    }

    private void UpdateSelectedLabels(string binary, string metadata)
    {
        _binaryLabel.Text = "Executable: " + binary;
        _metadataLabel.Text = "Metadata: " + metadata;
        SetStatus("Files ready.");
    }

    private async Task RunDumpAsync()
    {
        if (_busy || _binaryPath is null || _metadataPath is null) { SetStatus("Pilih APK atau pasangan file terlebih dahulu."); return; }
        _busy = true;
        _dumpCts = new CancellationTokenSource();
        _cancelButton!.IsEnabled = true;
        try
        {
            var output = Path.Combine(FileSystem.AppDataDirectory, "Dumps", DateTime.UtcNow.ToString("yyyyMMdd-HHmmss"));
            Directory.CreateDirectory(output);
            _log.Text = string.Empty;
            SetStatus("Dump berjalan…");
            var config = CurrentConfig();
            var binaryPath = _binaryPath;
            var metadataPath = _metadataPath;
            var dumpAddress = ParseHex(_dumpAddress.Text);
            var codeRegistration = ParseHex(_codeRegistration.Text);
            var metadataRegistration = ParseHex(_metadataRegistration.Text);
            var fatIndex = int.TryParse(_fatIndex.Text, out var selectedFatIndex) ? selectedFatIndex : 0;
            var token = _dumpCts.Token;
            await Task.Run(() => DumperRunner.Run(binaryPath, metadataPath, output, config,
                dumpAddress, codeRegistration, metadataRegistration, fatIndex,
                line => MainThread.BeginInvokeOnMainThread(() => { _log.Text += line + Environment.NewLine; _status.Text = line; }),
                token));
            token.ThrowIfCancellationRequested();
            await CopyBundledScriptsAsync(output);
            await File.WriteAllTextAsync(Path.Combine(output, "dump-meta.json"), JsonSerializer.Serialize(new
            {
                createdAtUtc = DateTime.UtcNow,
                executable = Path.GetFileName(binaryPath),
                metadata = Path.GetFileName(metadataPath)
            }, new JsonSerializerOptions { WriteIndented = true }));
            _lastOutput = output;
            await RefreshHistory();
            SetStatus("Selesai. Output disimpan di app storage; ekspor sebagai ZIP untuk memilih lokasi berbagi.");
        }
        catch (OperationCanceledException) { SetStatus("Dump cancelled. Partial output may remain in app storage."); }
        catch (Exception e) { SetStatus(e.Message); _log.Text += e + Environment.NewLine; }
        finally
        {
            _busy = false;
            _cancelButton!.IsEnabled = false;
            _dumpCts?.Dispose();
            _dumpCts = null;
        }
    }

    private Task CancelDump()
    {
        _dumpCts?.Cancel();
        return Task.CompletedTask;
    }

    private Config CurrentConfig() => new()
    {
        DumpMethod = _dumpMethod.IsToggled, DumpField = _dumpField.IsToggled,
        DumpProperty = _dumpProperty.IsToggled, DumpAttribute = _dumpAttribute.IsToggled,
        DumpFieldOffset = _dumpFieldOffset.IsToggled, DumpMethodOffset = _dumpMethodOffset.IsToggled,
        DumpTypeDefIndex = _dumpTypeDefIndex.IsToggled,
        GenerateStruct = _generateStruct.IsToggled, GenerateDummyDll = _generateDummyDll.IsToggled,
        DummyDllAddToken = _dummyDllAddToken.IsToggled,
        ForceIl2CppVersion = _forceIl2CppVersion.IsToggled,
        ForceVersion = double.TryParse(_forceVersion.Text, out var version) ? version : 24.3,
        ForceDump = _forceDump.IsToggled, NoRedirectedPointer = _noRedirectedPointer.IsToggled,
    };

    private async Task LoadConfigAsync()
    {
        try
        {
            var file = await FilePicker.Default.PickAsync(new PickOptions { PickerTitle = "Pilih config.json" });
            if (file is null) return;
            await using var stream = await file.OpenReadAsync();
            var config = await JsonSerializer.DeserializeAsync<Config>(stream) ?? throw new InvalidDataException("Config tidak valid.");
            ApplyConfig(config);
            SetStatus("Config dimuat.");
        }
        catch (Exception e) { SetStatus(e.Message); }
    }

    private async Task SaveConfigAsync()
    {
        try
        {
            var path = Path.Combine(FileSystem.AppDataDirectory, "config.json");
            await File.WriteAllTextAsync(path, JsonSerializer.Serialize(CurrentConfig(), new JsonSerializerOptions { WriteIndented = true }));
            await Share.Default.RequestAsync(new ShareFileRequest("Bagikan config.json", new ShareFile(path)));
            SetStatus("Config disimpan lokal dan siap dibagikan.");
        }
        catch (Exception e) { SetStatus(e.Message); }
    }

    private void ApplyConfig(Config config)
    {
        _dumpMethod.IsToggled = config.DumpMethod; _dumpField.IsToggled = config.DumpField;
        _dumpProperty.IsToggled = config.DumpProperty; _dumpAttribute.IsToggled = config.DumpAttribute;
        _dumpFieldOffset.IsToggled = config.DumpFieldOffset; _dumpMethodOffset.IsToggled = config.DumpMethodOffset;
        _dumpTypeDefIndex.IsToggled = config.DumpTypeDefIndex; _generateStruct.IsToggled = config.GenerateStruct;
        _generateDummyDll.IsToggled = config.GenerateDummyDll; _dummyDllAddToken.IsToggled = config.DummyDllAddToken;
        _forceIl2CppVersion.IsToggled = config.ForceIl2CppVersion; _forceVersion.Text = config.ForceVersion.ToString();
        _forceDump.IsToggled = config.ForceDump; _noRedirectedPointer.IsToggled = config.NoRedirectedPointer;
    }

    private static readonly string[] BundledScripts =
    [
        "ida.py", "ida_py3.py", "ida_with_struct.py", "ida_with_struct_py3.py",
        "ghidra.py", "ghidra_with_struct.py", "ghidra_wasm.py", "hopper-py3.py",
        "il2cpp_header_to_binja.py", "il2cpp_header_to_ghidra.py",
        "Il2CppBinaryNinja/__init__.py", "Il2CppBinaryNinja/plugin.json",
    ];

    private static async Task CopyBundledScriptsAsync(string output)
    {
        foreach (var relative in BundledScripts)
        {
            await using var input = await FileSystem.OpenAppPackageFileAsync("scripts/" + relative);
            var target = Path.Combine(output, "scripts", relative.Replace('/', Path.DirectorySeparatorChar));
            Directory.CreateDirectory(Path.GetDirectoryName(target)!);
            await using var destination = File.Create(target);
            await input.CopyToAsync(destination);
        }
    }

    private Task RefreshHistory()
    {
        _historyList.Children.Clear();
        var root = Path.Combine(FileSystem.AppDataDirectory, "Dumps");
        if (!Directory.Exists(root))
        {
            _historyList.Children.Add(new Label { Text = "No completed dumps yet." });
            return Task.CompletedTask;
        }
        var completed = Directory.GetDirectories(root)
            .Where(dir => File.Exists(Path.Combine(dir, "dump-meta.json")))
            .OrderByDescending(Directory.GetLastWriteTimeUtc)
            .Take(30)
            .ToList();
        if (completed.Count == 0)
            _historyList.Children.Add(new Label { Text = "No completed dumps yet." });
        foreach (var directory in completed)
        {
            var name = Path.GetFileName(directory);
            var count = Directory.GetFiles(directory, "*", SearchOption.AllDirectories).Length;
            _historyList.Children.Add(new HorizontalStackLayout
            {
                Spacing = 10,
                Children =
                {
                    new Label { Text = $"{name} · {count} files", VerticalOptions = LayoutOptions.Center, HorizontalOptions = LayoutOptions.Fill },
                    ActionButton("Export", () => ExportDumpAsync(directory))
                }
            });
        }
        return Task.CompletedTask;
    }

    private async Task ExportLatestAsync()
    {
        var output = _lastOutput;
        if (output is null || !Directory.Exists(output))
        {
            output = Directory.Exists(Path.Combine(FileSystem.AppDataDirectory, "Dumps"))
                ? Directory.GetDirectories(Path.Combine(FileSystem.AppDataDirectory, "Dumps"))
                    .Where(dir => File.Exists(Path.Combine(dir, "dump-meta.json")))
                    .OrderByDescending(Directory.GetLastWriteTimeUtc).FirstOrDefault()
                : null;
        }
        if (output is null) { SetStatus("Belum ada hasil dump untuk diekspor."); return; }
        await ExportDumpAsync(output);
    }

    private async Task ExportDumpAsync(string output)
    {
        if (!Directory.Exists(output)) { SetStatus("Folder dump tidak ditemukan."); return; }
        try
        {
            var zipPath = Path.Combine(FileSystem.CacheDirectory, "il2cpp-dump-" + Path.GetFileName(output) + ".zip");
            if (File.Exists(zipPath)) File.Delete(zipPath);
            ZipFile.CreateFromDirectory(output, zipPath);
            await Share.Default.RequestAsync(new ShareFileRequest("Ekspor hasil dump", new ShareFile(zipPath)));
        }
        catch (Exception e) { SetStatus(e.Message); }
    }

    private static ulong ParseHex(string? value)
    {
        if (string.IsNullOrWhiteSpace(value)) return 0;
        var text = value.Trim();
        if (text.StartsWith("0x", StringComparison.OrdinalIgnoreCase)) text = text[2..];
        return ulong.TryParse(text, System.Globalization.NumberStyles.HexNumber, null, out var parsed) ? parsed : 0;
    }

    private void SetStatus(string text) => MainThread.BeginInvokeOnMainThread(() => _status.Text = text);
}
