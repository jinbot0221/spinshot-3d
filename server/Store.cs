using Microsoft.EntityFrameworkCore;

sealed class Store(DbContextOptions<Store> options) : DbContext(options)
{
    public DbSet<Project> Projects => Set<Project>();
    public DbSet<Photo> Photos => Set<Photo>();
    public DbSet<Job> Jobs => Set<Job>();
    public DbSet<Defect> Defects => Set<Defect>();
    protected override void OnModelCreating(ModelBuilder model)
    {
        model.Entity<Photo>().HasIndex(p => new { p.ProjectId, p.Id }).IsUnique();
        model.Entity<Job>().HasIndex(j => new { j.ProjectId, j.Version }).IsUnique();
    }
}
sealed class Project(Guid id, string owner, string name, string barcode, string mode)
{
    public Guid Id { get; init; } = id;
    public string Owner { get; init; } = owner;
    public string Name { get; set; } = name;
    public string Barcode { get; set; } = barcode;
    public string Mode { get; init; } = mode;
    public string ManagementNumber => $"LS-{Id:N}".ToUpperInvariant();
}
sealed record Photo(Guid Id, Guid ProjectId, int Slot, long Size, string OriginalName)
{
    public bool Complete { get; set; }
    public int[]? PriceTag { get; set; }
}
sealed record Defect(Guid Id, Guid ProjectId, Guid PhotoId, double X, double Y, string Note);
sealed record Job(Guid Id, Guid ProjectId, int Version, string Mode, string Manifest)
{
    public string Status { get; set; } = "queued";
    public int Progress { get; set; }
    public string? Error { get; set; }
}
sealed record CreateProject(string Name, string Barcode, string Mode);
sealed record EditProject(string Name, string Barcode);
sealed record CreatePhoto(int Slot, long Size, string OriginalName);
sealed record CreateJob(Guid[] PhotoIds);
sealed record MarkDefect(Guid PhotoId, double X, double Y, string Note);
sealed record Login(string Username, string Password);
