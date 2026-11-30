package com.ollamapocket.app;

/** A reviewed local version locator. Android saved state contains no artifact text or URI. */
final class PendingProjectExport {
    final String projectId,artifactId,digest;
    final int ordinal;
    private PendingProjectExport(String projectId,String artifactId,int ordinal,String digest){
        this.projectId=projectId;this.artifactId=artifactId;this.ordinal=ordinal;this.digest=digest;
    }
    static PendingProjectExport restore(String projectId,String artifactId,int ordinal,String digest){
        if(!validId(projectId)||!validId(artifactId)||ordinal<1||ordinal>6||
                digest==null||!digest.matches("[0-9a-f]{64}"))return null;
        return new PendingProjectExport(projectId,artifactId,ordinal,digest);
    }
    static PendingProjectExport reviewed(String projectId,String artifactId,int ordinal,ArtifactFileExport selected){
        if(selected==null||selected.format!=ArtifactFileExport.Format.PROJECT_TEXT)
            throw new IllegalArgumentException("Invalid reviewed project version");
        PendingProjectExport result=restore(projectId,artifactId,ordinal,selected.digest());
        if(result==null)throw new IllegalArgumentException("Invalid reviewed project locator");
        return result;
    }
    ArtifactFileExport verify(String exactVersionText){
        ArtifactFileExport found=ArtifactFileExport.prepare(ArtifactFileExport.Format.PROJECT_TEXT,exactVersionText);
        if(!digest.equals(found.digest()))throw new IllegalArgumentException("Selected project version changed");
        return found;
    }
    private static boolean validId(String id){return id!=null&&id.matches("[A-Za-z0-9_-]{1,64}");}
}
