using System.Text.Json.Nodes;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Integrations.Gateway;
using Hopa.Windows.Storage;

namespace Hopa.Windows.Host;

/// <summary>
/// The two processes of one host session: the Kotlin engine host client and the
/// gateway. It owns their construction, events and shutdown; the window owns the
/// UI reactions.
/// </summary>
public sealed class EngineSession : IAsyncDisposable
{
    public EngineSession()
    {
        Client = new EngineHostClient();
        Client.LogReceived += line => Log?.Invoke(line);
        Client.DeviceRequested += message => DeviceRequested?.Invoke(message);
        Client.BrowserRequested += message => BrowserRequested?.Invoke(message);
        Client.ApprovalRequested += message => ApprovalRequested?.Invoke(message);
        Client.SessionUpdated += message => SessionUpdated?.Invoke(message);
        Client.StepReceived += message => StepReceived?.Invoke(message);
        Client.SecretPut += OnSecretPut;
        Gateway = CreateGateway();
    }

    public EngineHostClient Client { get; }

    public GatewayClient Gateway { get; private set; }

    public event Action<string>? Log;

    public event Action<JsonObject>? DeviceRequested;

    public event Action<JsonObject>? BrowserRequested;

    public event Action<JsonObject>? ApprovalRequested;

    public event Action<JsonObject>? SessionUpdated;

    public event Action<JsonObject>? StepReceived;

    /// <summary>Raised for the current gateway whenever its status or phone set changes.</summary>
    public event Action<GatewayClient>? GatewayStateChanged;

    public event Action<JsonObject>? TaskReceived;

    /// <summary>The family board's private-scope keys in Credential Manager (WD3).</summary>
    public BoardSecrets BoardSecrets { get; } = new();

    /// <summary>
    /// Starts the gateway after the window has subscribed to its events, and hands the sidecar the
    /// board keys this PC keeps, in memory only.
    /// </summary>
    public void Start()
    {
        Gateway.Start();
        var unowned = BoardSecrets.ForgetUnowned();
        if (unowned > 0)
        {
            Log?.Invoke($"board: removed {unowned} kept key(s) that named no device");
        }

        Client.SendSecretsLoaded(BoardSecrets.LoadAll());
    }

    /// <summary>A new private-scope key from the sidecar: kept, never logged (only its epoch).</summary>
    private void OnSecretPut(string scope, string deviceId, int epoch, string key)
    {
        if (scope != "private")
        {
            return;
        }

        var kept = BoardSecrets.Put(deviceId, epoch, key);
        Log?.Invoke(kept
            ? $"board: kept the private key of epoch {epoch} in Credential Manager"
            : $"board: Credential Manager refused the private key of epoch {epoch}");
    }

    public async Task RestartGatewayAsync()
    {
        await Gateway.DisposeAsync();
        Gateway = CreateGateway();
        Gateway.Start();
    }

    public async ValueTask DisposeAsync()
    {
        await Gateway.DisposeAsync();
        await Client.DisposeAsync();
    }

    private GatewayClient CreateGateway()
    {
        var gateway = new GatewayClient();
        gateway.StateChanged += () => GatewayStateChanged?.Invoke(gateway);
        gateway.TaskReceived += message => TaskReceived?.Invoke(message);
        return gateway;
    }
}
