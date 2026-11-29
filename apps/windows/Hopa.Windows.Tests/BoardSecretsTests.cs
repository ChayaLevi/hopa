using Hopa.Windows.Storage;
using Xunit;

namespace Hopa.Windows.Tests;

public sealed class BoardSecretsTests
{
    private sealed class MemorySecrets : ISecretStore
    {
        public Dictionary<string, string> Values { get; } = new();

        public bool Refuse { get; set; }

        public string Read(string name) => Values.TryGetValue(name, out var value) ? value : "";

        public bool Write(string name, string secret)
        {
            if (Refuse)
            {
                return false;
            }

            Values[name] = secret;
            return true;
        }

        public bool Delete(string name) => Values.Remove(name);
    }

    [Fact]
    public void KeysAreKeptPerEpochAndLoadedOldestFirst()
    {
        var store = new MemorySecrets();
        var secrets = new BoardSecrets(store, "t");

        Assert.True(secrets.Put(2, "key-two"));
        Assert.True(secrets.Put(1, "key-one"));
        Assert.True(secrets.Put(2, "key-two"));

        Assert.Equal(new[] { (1, "key-one"), (2, "key-two") }, secrets.LoadAll());
        Assert.Equal("1,2", store.Values["t.epochs"]);
    }

    [Fact]
    public void AnIndexedEpochWithoutItsEntryIsSkipped()
    {
        var store = new MemorySecrets();
        store.Values["t.epochs"] = "1,x,3";
        store.Values["t.3"] = "key-three";

        Assert.Equal(new[] { (3, "key-three") }, new BoardSecrets(store, "t").LoadAll());
    }

    [Fact]
    public void ARefusedWriteOrABadEpochIsReported()
    {
        var store = new MemorySecrets { Refuse = true };
        var secrets = new BoardSecrets(store, "t");
        Assert.False(secrets.Put(1, "key"));
        store.Refuse = false;
        Assert.False(secrets.Put(0, "key"));
        Assert.False(secrets.Put(1, ""));
        Assert.Empty(secrets.LoadAll());
    }

    [Fact]
    public void ClearForgetsEveryKey()
    {
        var store = new MemorySecrets();
        var secrets = new BoardSecrets(store, "t");
        secrets.Put(1, "a");
        secrets.Put(2, "b");

        secrets.Clear();

        Assert.Empty(store.Values);
        Assert.Empty(secrets.LoadAll());
    }
}
