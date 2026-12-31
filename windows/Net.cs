using System.Net.NetworkInformation;

namespace HaloPilot;

/// <summary>Whether the internet is there. Work that needs it waits, and goes on by itself.</summary>
public static class Net
{
    static readonly HttpClient web = new() { Timeout = TimeSpan.FromSeconds(6) };
    /// <summary>The tests take the internet away with this.</summary>
    public static Func<bool>? Pretend;
    public static bool Up()
    {
        if (Pretend != null) return Pretend(); if (!NetworkInterface.GetIsNetworkAvailable()) return false;
        foreach (var u in new[] { "http://www.msftconnecttest.com/connecttest.txt", "https://api.anthropic.com" }) try { using var r = web.Send(new HttpRequestMessage(HttpMethod.Get, u), HttpCompletionOption.ResponseHeadersRead); return true; } catch (Exception e) when (e is HttpRequestException or TaskCanceledException) { }
        return false;
    }
}
