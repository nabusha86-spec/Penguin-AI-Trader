using System.Text.Json;

namespace TitanEngine.Core;

public sealed record BinodexSignalHistoryEntry(
    string Pair,
    int TimeframeSeconds,
    DateTimeOffset SignalTime,
    string Direction,
    double Confidence,
    double SignalPrice,
    double? NextCandleOpen,
    string? ActualDirection,
    bool? ForecastCorrect);

public sealed class BinodexSignalHistory
{
    private readonly string _path;
    private readonly object _gate = new();

    public BinodexSignalHistory(string? path = null)
    {
        _path = path ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "TitanEngine",
            "binodex-signal-history.json");
    }

    public void Record(BinodexSignalHistoryEntry entry)
    {
        lock (_gate)
        {
            var entries = Read().ToList();
            entries.Add(entry);
            if (entries.Count > 1000)
                entries.RemoveRange(0, entries.Count - 1000);
            Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
            File.WriteAllText(_path, JsonSerializer.Serialize(entries));
        }
    }

    public IReadOnlyList<BinodexSignalHistoryEntry> Read()
    {
        lock (_gate)
        {
            if (!File.Exists(_path))
                return Array.Empty<BinodexSignalHistoryEntry>();
            try
            {
                return JsonSerializer.Deserialize<List<BinodexSignalHistoryEntry>>(
                    File.ReadAllText(_path)) ?? new List<BinodexSignalHistoryEntry>();
            }
            catch (JsonException)
            {
                return Array.Empty<BinodexSignalHistoryEntry>();
            }
        }
    }

    public (int Total, int Correct, double Accuracy) GetAccuracy()
    {
        var entries = Read().ToList();
        var checkedEntries = entries.Where(x => x.ForecastCorrect is not null).ToList();
        var correct = checkedEntries.Count(x => x.ForecastCorrect == true);
        var accuracy = checkedEntries.Count == 0
            ? 0
            : correct * 100d / checkedEntries.Count;
        return (checkedEntries.Count, correct, accuracy);
    }

    public void UpdateForecast(DateTimeOffset candleOpenTime,
        double nextCandleOpen, string actualDirection)
    {
        lock (_gate)
        {
            var entries = Read().ToList();
            var entry = entries.LastOrDefault(x =>
                x.NextCandleOpen is null &&
                x.SignalTime <= candleOpenTime);
            if (entry is null)
                return;
            var index = entries.IndexOf(entry);
            entries[index] = entry with
            {
                NextCandleOpen = nextCandleOpen,
                ActualDirection = actualDirection,
                ForecastCorrect = entry.Direction == actualDirection
            };
            Directory.CreateDirectory(Path.GetDirectoryName(_path)!);
            File.WriteAllText(_path, JsonSerializer.Serialize(entries));
        }
    }
}
