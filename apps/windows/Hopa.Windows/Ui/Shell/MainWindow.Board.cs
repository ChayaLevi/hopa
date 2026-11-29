using System.IO;
using System.Windows;
using Hopa.Windows.Integrations.Engine;

namespace Hopa.Windows.Ui.Shell;

/// <summary>The family board in the window (W2): toasts by tag, and the board pages.</summary>
public partial class MainWindow : Window
{
    private BoardToasts? boardToasts;

    /// <summary>Wires the board's events once the engine is up. Toast and page reactions run on the UI thread.</summary>
    private void AttachBoard(EngineHostClient engine)
    {
        var surface = (IToastSurface?)WinRtToastSurface.TryCreate(
            Path.Combine(AppContext.BaseDirectory, "hopa.ico"),
            line => Log(line))
            ?? new BalloonToastSurface((title, body) => tray?.ShowBalloon(title, body, record: false));
        boardToasts = new BoardToasts(
            surface,
            (key, action) => action == "snooze" ? engine.SnoozeAlertAsync(key) : engine.AnswerAlertAsync(key, action),
            line => Dispatcher.BeginInvoke(() => Log(line)));
        Log(boardToasts.CanRemove ? "board: Windows toasts by tag" : "board: balloon toasts (no removal)");
        engine.AlertShown += alert => Dispatcher.BeginInvoke(() => boardToasts.Show(alert));
        engine.AlertCancelled += key => Dispatcher.BeginInvoke(() => boardToasts.Cancel(key));
        engine.BoardDropped += (_, code) => Dispatcher.BeginInvoke(() => Log($"board: a change was not kept ({code})"));
    }
}
