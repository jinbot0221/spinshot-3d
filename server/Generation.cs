using System.Diagnostics;
using Microsoft.EntityFrameworkCore;

sealed class Paths(string root)
{
    public SemaphoreSlim UploadLock { get; } = new(1);
    public SemaphoreSlim JobLock { get; } = new(1);
    public string Original(Photo photo) => Path.Combine(root, "originals", photo.ProjectId.ToString("N"), photo.Id.ToString("N") + ".jpg");
    public long Length(Photo photo) => File.Exists(Original(photo)) ? new FileInfo(Original(photo)).Length : 0;
    public string Job(Guid id) => Path.Combine(root, "jobs", id.ToString("N"));
    public string Output(Guid id) => Path.Combine(Job(id), "output");
}

sealed class Generation(IServiceScopeFactory scopes, IConfiguration config, Paths paths, ILogger<Generation> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        using (var scope = scopes.CreateScope())
        {
            var db = scope.ServiceProvider.GetRequiredService<Store>();
            await db.Jobs.Where(j => j.Status == "running")
                .ExecuteUpdateAsync(update => update.SetProperty(j => j.Status, "queued").SetProperty(j => j.Progress, 0), stoppingToken);
        }
        while (!stoppingToken.IsCancellationRequested)
        {
            using var scope = scopes.CreateScope();
            var db = scope.ServiceProvider.GetRequiredService<Store>();
            var job = await db.Jobs.Where(j => j.Status == "queued").OrderBy(j => j.Version).FirstOrDefaultAsync(stoppingToken);
            if (job is null)
            {
                await Task.Delay(TimeSpan.FromSeconds(2), stoppingToken);
                continue;
            }
            job.Status = "running";
            await db.SaveChangesAsync(stoppingToken);
            try
            {
                await Generate(db, job, stoppingToken);
                job.Status = "done";
                job.Progress = 100;
            }
            catch (OperationCanceledException) when (stoppingToken.IsCancellationRequested) { return; }
            catch (Exception error)
            {
                logger.LogError(error, "Generation failed for {JobId}", job.Id);
                job.Status = "failed";
                job.Error = "이미지 또는 3D 처리 실패. 서버 로그를 확인하세요.";
            }
            await db.SaveChangesAsync(stoppingToken);
        }
    }

    private async Task Generate(Store db, Job job, CancellationToken cancellation)
    {
        var directory = paths.Job(job.Id);
        if (Directory.Exists(directory)) Directory.Delete(directory, recursive: true);
        Directory.CreateDirectory(directory);
        var manifest = Path.Combine(directory, "manifest.json");
        await File.WriteAllTextAsync(manifest, job.Manifest, cancellation);
        var start = new ProcessStartInfo(config["Worker:Python"] ?? "python")
        {
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };
        start.ArgumentList.Add(Path.GetFullPath(config["Worker:Script"] ?? "../worker/process.py"));
        start.ArgumentList.Add(manifest);
        start.ArgumentList.Add(paths.Output(job.Id));
        using var process = Process.Start(start) ?? throw new InvalidOperationException("Could not start worker");
        var errors = process.StandardError.ReadToEndAsync(cancellation);
        try
        {
            while (await process.StandardOutput.ReadLineAsync(cancellation) is { } line)
            {
                if (!line.StartsWith("PROGRESS ") || !int.TryParse(line.AsSpan(9), out var progress)) continue;
                job.Progress = Math.Clamp(progress, 0, 99);
                await db.SaveChangesAsync(cancellation);
            }
            await process.WaitForExitAsync(cancellation);
            var stderr = await errors;
            if (process.ExitCode != 0) throw new InvalidOperationException(stderr);
        }
        finally
        {
            if (!process.HasExited) process.Kill(entireProcessTree: true);
        }
    }
}
