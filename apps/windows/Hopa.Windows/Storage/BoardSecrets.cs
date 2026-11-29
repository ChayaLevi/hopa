namespace Hopa.Windows.Storage;

/// <summary>Named secrets; Windows Credential Manager in the app, a dictionary in tests.</summary>
public interface ISecretStore
{
    string Read(string name);

    bool Write(string name, string secret);

    bool Delete(string name);
}

/// <summary>The app's <see cref="ISecretStore"/>: Credential Manager, per user.</summary>
public sealed class CredentialSecretStore : ISecretStore
{
    public string Read(string name) => CredentialStore.Read(name);

    public bool Write(string name, string secret) => CredentialStore.Write(name, secret);

    public bool Delete(string name) => CredentialStore.Delete(name);
}

/// <summary>
/// The family board's private-scope keys on this PC (WD3): one Credential Manager entry per key
/// epoch, plus an index of the epochs. The sidecar sends a new key with `secret.put` and gets
/// them all back with `secret.loaded` at start, in memory only. Nothing here logs a key.
/// </summary>
public sealed class BoardSecrets
{
    public const string Prefix = "hopa.board.private";
    private readonly ISecretStore store;
    private readonly string prefix;

    public BoardSecrets(ISecretStore? store = null, string prefix = Prefix)
    {
        this.store = store ?? new CredentialSecretStore();
        this.prefix = prefix;
    }

    private string IndexName => $"{prefix}.epochs";

    private string KeyName(int epoch) => $"{prefix}.{epoch}";

    /// <summary>Keeps the key of <paramref name="epoch"/>. Returns false when Credential Manager refused it.</summary>
    public bool Put(int epoch, string keyB64)
    {
        if (epoch < 1 || keyB64.Length == 0)
        {
            return false;
        }

        if (!store.Write(KeyName(epoch), keyB64))
        {
            return false;
        }

        var epochs = Epochs();
        if (!epochs.Contains(epoch))
        {
            epochs.Add(epoch);
        }

        return store.Write(IndexName, string.Join(",", epochs.OrderBy(value => value)));
    }

    /// <summary>Every key this PC keeps, oldest epoch first; an epoch without its entry is skipped.</summary>
    public IReadOnlyList<(int Epoch, string KeyB64)> LoadAll() =>
        Epochs()
            .OrderBy(value => value)
            .Select(epoch => (epoch, store.Read(KeyName(epoch))))
            .Where(pair => pair.Item2.Length > 0)
            .ToList();

    /// <summary>Forgets every key (this PC left the group or lost <c>board.private</c>).</summary>
    public void Clear()
    {
        foreach (var epoch in Epochs())
        {
            store.Delete(KeyName(epoch));
        }

        store.Delete(IndexName);
    }

    private List<int> Epochs() =>
        store.Read(IndexName)
            .Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Select(text => int.TryParse(text, out var epoch) ? epoch : 0)
            .Where(epoch => epoch > 0)
            .Distinct()
            .ToList();
}
