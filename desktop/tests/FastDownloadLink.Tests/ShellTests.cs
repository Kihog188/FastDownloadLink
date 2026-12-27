using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Automation;
using System.Windows.Automation.Peers;
using System.Windows.Automation.Provider;
using System.Windows.Interop;
using FastDownloadLink.App.Controls;
using FastDownloadLink.App.Services;
using FastDownloadLink.App.ViewModels;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;
using Xunit;

namespace FastDownloadLink.Tests;

/// <summary>Nothing is really started: the requests to Windows are only recorded.</summary>
public sealed class ShellServiceTests : IDisposable
{
    private readonly TestFolder _folder = new();
    private readonly List<ProcessStartInfo> _started = new();
    private readonly ShellService _shell;
    private int _error;
    private int _thread;

    public ShellServiceTests() => _shell = new ShellService(info =>
    {
        _thread = Thread.CurrentThread.ManagedThreadId;
        _started.Add(info);
        if (_error != 0) throw new Win32Exception(_error);
    });

    public void Dispose() => _folder.Dispose();

    private string Create(string name)
    {
        File.WriteAllText(_folder.Combine(name), "");
        return _folder.Combine(name);
    }

    [Fact]
    public async Task Programs_are_never_started()
    {
        foreach (var name in new[] { "a.exe", "a.mp4.scr", "a.bat", "a.lnk", "a" })
        {
            Assert.Equal(OpenFileResult.Refused, await _shell.OpenFileAsync(Create(name)));
        }

        Assert.Empty(_started);
        Assert.Equal(OpenFileResult.Missing, await _shell.OpenFileAsync(_folder.Combine("gone.mp4")));
        Assert.Equal(OpenFileResult.Opened, await _shell.OpenFileAsync(Create("Tập 1.mp4")));
        Assert.Equal(_folder.Combine("Tập 1.mp4"), Assert.Single(_started).FileName);
        Assert.NotEqual(Thread.CurrentThread.ManagedThreadId, _thread);
    }

    [Theory]
    [InlineData(1155, 2)]
    [InlineData(1223, 1)]
    public async Task Errors_of_windows_do_not_end_the_app(int error, int starts)
    {
        _error = error;
        Assert.Equal(OpenFileResult.Opened, await _shell.OpenFileAsync(Create("a.mkv")));
        Assert.Equal(starts, _started.Count);
        Assert.Equal(starts == 2 ? "openas" : "", _started.Last().Verb);
        Assert.Equal(error == 1223, await _shell.OpenWebPageAsync("https://example.com/"));
        Assert.True(await _shell.ShowInFolderAsync(_folder.Path, null));
        Assert.Equal(_folder.Path, _started.Last().FileName);
        Assert.False(await _shell.ShowInFolderAsync(_folder.Combine("gone"), null));
    }

    [Fact]
    public async Task The_folder_of_a_deleted_file_still_opens()
    {
        Assert.True(await _shell.ShowInFolderAsync(_folder.Path, _folder.Combine("gone.mp4")));
        Assert.Equal(_folder.Path, Assert.Single(_started).FileName);
    }
}

public class CheckListTests
{
    [Fact]
    public Task Rows_tell_whether_they_are_checked() => StaThread.RunAsync(() =>
    {
        var files = new[]
        {
            new FileItemViewModel(ViewModelFixture.Info("a", archive: "ZIP"), false, () => { }),
            new FileItemViewModel(ViewModelFixture.Info("b", archive: "ZIP", available: false), false, () => { }),
        };
        var list = new CheckList { ItemsSource = files };
        // Never shown.
        using var host = new HwndSource(new HwndSourceParameters("test", 300, 300) { WindowStyle = 0 }) { RootVisual = list };
        list.UpdateLayout();
        var rows = UIElementAutomationPeer.CreatePeerForElement(list).GetChildren().OfType<ListBoxItemAutomationPeer>().ToList();
        Assert.Equal(2, rows.Count);
        var toggles = rows.Select(row => (IToggleProvider)row.GetPattern(PatternInterface.Toggle)).ToList();
        Assert.Equal(ToggleState.Off, toggles[0].ToggleState);
        list.Toggle(files[0]);
        Assert.Equal(ToggleState.On, toggles[0].ToggleState);
        toggles[0].Toggle();
        Assert.False(files[0].IsChecked);
        Assert.Throws<ElementNotEnabledException>(() => toggles[1].Toggle());
        Assert.NotNull(rows[0].GetPattern(PatternInterface.SelectionItem));
        return true;
    });
}
